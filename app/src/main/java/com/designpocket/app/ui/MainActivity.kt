package com.designpocket.app.ui

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.*
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkManager
import com.designpocket.app.R
import com.designpocket.app.data.*
import com.designpocket.app.databinding.ActivityMainBinding
import com.designpocket.app.databinding.ScreenToolsBinding
import com.designpocket.app.domain.ColorTools
import com.designpocket.app.work.Notifications
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.messaging.FirebaseMessaging
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private var _binding: ActivityMainBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val vm: PocketViewModel by viewModels()
    private val repo get() = vm.repo
    private var renderJob: Job? = null
    private var editorName: EditText? = null
    private var editorProject: Spinner? = null
    private var currentProjects = emptyList<Project>()
    private var syncRunning = false
    private val photoGallery = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null)
            launchAction {
                val bitmap = contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
                if (bitmap != null) saveAvatar(bitmap)
            }
    }
    private val photoCamera = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) saveAvatar(bitmap)
    }

    private fun avatarFile() = java.io.File(filesDir, "avatar_${repo.owner}.jpg")

    // Уменьшаем фото и сохраняем аватар для текущего пользователя
    private fun saveAvatar(bitmap: android.graphics.Bitmap) {
        val scale = minOf(1f, 512f / maxOf(bitmap.width, bitmap.height))
        val scaled = android.graphics.Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
        avatarFile().outputStream().use {
            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it)
        }
        if (vm.screen == "profile") render()
    }

    private fun avatarDialog() {
        AlertDialog.Builder(this).setTitle(R.string.photo_title)
            .setItems(arrayOf(
                getString(R.string.photo_gallery),
                getString(R.string.photo_camera),
                getString(R.string.photo_remove)
            )) { _, index ->
                when (index) {
                    0 -> photoGallery.launch("image/*")
                    1 -> try {
                        photoCamera.launch(null)
                    } catch (e: ActivityNotFoundException) {
                        toast(getString(R.string.photo_unavailable))
                    }
                    2 -> {
                        avatarFile().delete()
                        render()
                    }
                }
            }
            .show()
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!it) toast(getString(R.string.ui_1))
    }

    // Настраиваем интерфейс и обновляем данные после фоновой синхронизации
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        _binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        if (savedInstanceState == null && vm.screen == "welcome" &&
            (repo.auth?.currentUser != null || repo.prefs.getBoolean("guest_active", false)))
            vm.screen = "home"
        binding.back.setImageResource(R.drawable.ic_back)
        binding.back.setColorFilter(c(R.color.primary))
        binding.back.setOnClickListener { back() }
        binding.about.setOnClickListener {
            if (vm.screen == "profile")
                navigate("settings")
            else
                startActivity(Intent(this, AuthorActivity::class.java))
        }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    back()
                }
            }
        )
        Notifications.sync(this, repo.owner)
        var lastCompletion = 0L
        WorkManager.getInstance(this).getWorkInfosByTagLiveData("pocket_sync").observe(this) { jobs ->
            val completed = repo.prefs.getLong("last_sync_${repo.owner}", 0)
            if (jobs.any { it.state == androidx.work.WorkInfo.State.SUCCEEDED } && completed > lastCompletion) {
                lastCompletion = completed
                if (vm.screen in listOf("home", "palettes", "profile")) render()
            }
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null && vm.screen in listOf("profile", "home", "palettes")) render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (vm.screen == "editor") captureDraft()
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        renderJob?.cancel()
        _binding = null
        super.onDestroy()
    }

    private fun c(id: Int) = ContextCompat.getColor(this, id)

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()

    private fun launchAction(action: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                action()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                toast(getString(R.string.ui_2))
            }
        }
    }

    private fun navigate(screen: String) {
        vm.screen = screen
        render()
    }

    // Возвращаемся на предыдущий экран в зависимости от текущего раздела
    private fun back() {
        when (vm.screen) {
            "home", "welcome" -> finish()
            "login" -> navigate(vm.authReturn)
            "register" -> navigate(vm.registerReturn)
            "forgot" -> navigate("login")
            "editor" -> AlertDialog.Builder(this).setTitle(getString(R.string.ui_3))
                .setMessage(getString(R.string.ui_4))
                .setNegativeButton(getString(R.string.ui_5), null)
                .setPositiveButton(getString(R.string.ui_6)) { _, _ ->
                    navigate(if (vm.draft?.id == vm.selectedId && vm.selectedId.isNotBlank()) "detail" else vm.editorReturn)
                }
                .show()
            "detail" -> navigate(vm.detailReturn)
            "picker" -> navigate(vm.pickerReturn)
            "contrast" -> navigate(vm.contrastReturn)
            "settings" -> navigate("profile")
            "notifications" -> navigate("settings")
            else -> navigate("home")
        }
    }

    // Общие компоненты интерфейса
    private fun text(
        value: String,
        size: Float = 16f,
        bold: Boolean = false,
        color: Int = R.color.ink
    ): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(c(color))
            val font = when {
                bold && size >= 24f -> R.font.manrope_bold
                bold -> R.font.manrope_semibold
                color == R.color.muted || size <= 14f -> R.font.manrope_medium
                else -> R.font.manrope_regular
            }
            typeface = resources.getFont(font)
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    private fun rounded(fill: Int, radius: Int = 16, stroke: Int? = null) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            stroke?.let { setStroke(dp(1), it) }
        }

    private fun centerLabel(value: String, size: Float, bold: Boolean = false, color: Int = R.color.ink) =
        text(value, size, bold, color).apply { gravity = Gravity.CENTER }

    private fun centeredIcon(parent: LinearLayout, drawable: Int, size: Int = 64, top: Int = 0, bottom: Int = 0) {
        val image = ImageView(this).apply {
            setImageResource(drawable)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        parent.addView(
            image,
            LinearLayout.LayoutParams(dp(size), dp(size)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(top)
                bottomMargin = dp(bottom)
            }
        )
    }

    private fun rowDivider(parent: LinearLayout) {
        parent.addView(
            View(this).apply { setBackgroundColor(c(R.color.outline)) },
            LinearLayout.LayoutParams(-1, dp(1))
        )
    }

    private fun vertical() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun horizontal() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun add(parent: LinearLayout, view: View, top: Int = 0, bottom: Int = 0) {
        parent.addView(
            view,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(top)
                bottomMargin = dp(bottom)
            }
        )
    }

    private fun weight(parent: LinearLayout, view: View) {
        parent.addView(view, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun card(parent: LinearLayout, soft: Boolean = false): LinearLayout =
        vertical().apply {
            setBackgroundResource(if (soft) R.drawable.bg_soft else R.drawable.bg_card)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            add(parent, this, 10)
        }

    private fun section(parent: LinearLayout, value: String) = add(parent, text(value, 19f, true, R.color.primary), 18, 2)

    private fun btn(
        parent: LinearLayout,
        label: String,
        secondary: Boolean = false,
        action: () -> Unit
    ): MaterialButton =
        MaterialButton(this).apply {
            text = label
            isAllCaps = false
            typeface = resources.getFont(R.font.manrope_semibold)
            textSize = 14f
            minHeight = dp(48)
            minimumHeight = dp(48)
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp(12)
            backgroundTintList = android.content.res.ColorStateList.valueOf(c(if (secondary) R.color.soft else R.color.primary))
            setTextColor(c(if (secondary) R.color.primary else R.color.on_primary))
            setOnClickListener { action() }
            add(parent, this, 6)
        }

    private fun small(label: String, action: () -> Unit) =
        TextView(this).apply {
            text = label
            typeface = resources.getFont(R.font.manrope_medium)
            textSize = 15f
            setTextColor(c(R.color.primary))
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minWidth = dp(48)
            setPadding(dp(8), 0, dp(8), 0)
            setBackgroundResource(android.R.drawable.list_selector_background)
            setOnClickListener { action() }
        }

    private fun icon(id: Int, size: Int = 24) =
        ImageView(this).apply {
            setImageResource(id)
            setColorFilter(c(R.color.primary))
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    private fun field(
        parent: LinearLayout,
        label: String,
        initial: String = "",
        type: Int = android.text.InputType.TYPE_CLASS_TEXT
    ): EditText {
        add(parent, text(label, 14f, true, R.color.primary), 12)
        return EditText(this).apply {
            setText(initial)
            inputType = type
            setSingleLine(true)
            textSize = 16f
            setTextColor(c(R.color.ink))
            setHintTextColor(c(R.color.muted))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundResource(R.drawable.bg_card)
            minHeight = dp(50)
            add(parent, this, 6)
        }
    }

    private fun swatch(hex: String): View =
        View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(hex))
                setStroke(dp(1), c(R.color.outline))
            }
            contentDescription = hex
        }

    private fun strip(parent: LinearLayout, colors: List<String>, height: Int = 45) {
        if (colors.isEmpty()) return
        val row = horizontal().apply {
            background = rounded(c(R.color.surface), 10, c(R.color.outline))
            clipToOutline = true
        }
        colors.forEach { hex ->
            row.addView(
                View(this).apply {
                    setBackgroundColor(Color.parseColor(hex))
                    contentDescription = hex
                },
                LinearLayout.LayoutParams(0, dp(height), 1f)
            )
        }
        add(parent, row, 10, 2)
    }

    private fun linkCard(
        parent: LinearLayout,
        drawable: Int,
        title: String,
        subtitle: String = "",
        action: () -> Unit
    ) {
        val box = card(parent)
        val row = horizontal()
        val image = icon(drawable, 48)
        image.setBackgroundResource(R.drawable.bg_soft)
        image.setPadding(dp(11), dp(11), dp(11), dp(11))
        row.addView(image)
        val words = vertical().apply { setPadding(dp(12), 0, dp(8), 0) }
        add(words, text(title, 16f, true))
        if (subtitle.isNotBlank()) add(words, text(subtitle, 14f, false, R.color.muted), 4)
        weight(row, words)
        row.addView(icon(R.drawable.ic_chevron, 20))
        add(box, row)
        box.setOnClickListener { action() }
        box.isFocusable = true
    }

    private fun titleFor(screen: String): String = when (screen) {
        "home" -> getString(R.string.app_name)
        "palettes" -> getString(R.string.ui_7)
        "tools" -> getString(R.string.ui_8)
        "profile" -> getString(R.string.ui_9)
        "welcome" -> ""
        "login" -> getString(R.string.ui_10)
        "register" -> getString(R.string.ui_11)
        "forgot" -> getString(R.string.ui_12)
        "editor" -> if (vm.draft?.id == vm.selectedId && vm.selectedId.isNotBlank())
            getString(R.string.ui_13)
        else
            getString(R.string.ui_14)
        "detail" -> getString(R.string.ui_15)
        "picker" -> getString(R.string.ui_16)
        "contrast" -> getString(R.string.ui_17)
        "settings" -> getString(R.string.ui_18)
        "notifications" -> getString(R.string.ui_19)
        else -> ""
    }
    private val mainScreens = listOf("home", "palettes", "tools", "profile")

    // Обновляем содержимое экрана и нижнюю навигацию.
    private fun render() {
        if (_binding == null) return
        renderJob?.cancel()
        editorName = null
        editorProject = null
        val screen = vm.screen
        binding.title.text = if (screen == "login") "" else titleFor(screen)
        binding.header.isVisible = screen != "welcome"
        binding.back.isVisible = screen !in mainScreens && screen != "welcome"
        binding.logo.isVisible = screen == "home"
        binding.about.isVisible = screen == "home"
        binding.about.setImageResource(R.drawable.ic_info)
        binding.about.setColorFilter(c(R.color.primary))
        binding.about.contentDescription = getString(R.string.about)
        binding.nav.isVisible = screen in mainScreens
        binding.nav.removeAllViews()
        if (binding.nav.isVisible) {
            val items = listOf(
                Triple("home", R.drawable.ic_home, getString(R.string.ui_20)),
                Triple("palettes", R.drawable.ic_grid, getString(R.string.ui_21)),
                Triple("tools", R.drawable.ic_pipette, getString(R.string.ui_8)),
                Triple("profile", R.drawable.ic_user, getString(R.string.ui_9))
            )
            items.forEach { (key, res, label) ->
                val tab = vertical().apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(5), 0, dp(5))
                    minimumHeight = dp(64)
                    contentDescription = label
                    isSelected = key == screen
                    setOnClickListener { if (key != screen) navigate(key) }
                }
                val pill = FrameLayout(this).apply {
                    if (key == screen) background = rounded(c(R.color.soft), 20)
                }
                val img = icon(res, 26).apply {
                    setColorFilter(c(if (key == screen) R.color.primary else R.color.muted))
                }
                pill.addView(img, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                tab.addView(pill, LinearLayout.LayoutParams(dp(56), dp(32)))
                tab.addView(
                    centerLabel(
                        label,
                        12f,
                        key == screen,
                        if (key == screen) R.color.primary else R.color.muted
                    ),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }
                )
                weight(binding.nav, tab)
            }
        }
        binding.content.removeAllViews()
        binding.scroll.scrollTo(0, 0)
        renderJob = lifecycleScope.launch {
            try {
                val parent = binding.content
                when (screen) {
                    "welcome" -> welcome(parent)
                    "login", "register", "forgot" -> auth(parent, screen)
                    "home" -> home(parent)
                    "palettes" -> palettes(parent)
                    "detail" -> detail(parent)
                    "editor" -> editor(parent)
                    "tools" -> tools(parent)
                    "picker" -> picker(parent)
                    "contrast" -> contrast(parent)
                    "profile" -> profile(parent)
                    "settings" -> settings(parent)
                    "notifications" -> notifications(parent)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (_binding != null) {
                    binding.content.removeAllViews()
                    add(binding.content, text(getString(R.string.ui_22)))
                    btn(binding.content, getString(R.string.ui_23)) { render() }
                }
            }
        }
    }

    private fun welcome(p: LinearLayout) {
        val brand = horizontal().apply { gravity = Gravity.CENTER }
        brand.addView(
            ImageView(this).apply { setImageResource(R.drawable.logo) },
            LinearLayout.LayoutParams(dp(48), dp(48))
        )
        brand.addView(text(getString(R.string.app_name), 23f, true, R.color.primary).apply { setPadding(dp(10), 0, 0, 0) })
        add(p, brand, 32, 20)
        val artwork = ImageView(this).apply {
            setImageResource(R.drawable.welcome_art)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        p.addView(artwork, LinearLayout.LayoutParams(-1, dp(232)))
        add(p, centerLabel(getString(R.string.ui_24), 16f, false, R.color.muted), 10, 18)
        btn(p, getString(R.string.ui_36)) {
            vm.authReturn = "welcome"
            navigate("login")
        }
        btn(p, getString(R.string.ui_26), true) {
            vm.authReturn = "welcome"
            vm.registerReturn = "welcome"
            navigate("register")
        }
        add(p, small(getString(R.string.ui_27)) { enterGuest() }, 8)
    }

    private fun enterGuest() {
        repo.auth?.signOut()
        repo.prefs.edit().putBoolean("guest_active", true).apply()
        navigate("home")
    }

    // Общие поля и проверки для входа, регистрации и восстановления пароля.
    private fun auth(p: LinearLayout, screen: String) {
        when (screen) {
            "login" -> {
                centeredIcon(p, R.drawable.logo, 62, 18, 5)
                add(
                    p,
                    centerLabel(getString(R.string.app_name), 16f, true, R.color.primary),
                    4,
                    20
                )
            }
            "forgot" -> centeredIcon(p, R.drawable.ic_mail_tile, 96, 16, 20)
        }
        if (screen != "register") {
            add(
                p,
                text(
                    getString(if (screen == "forgot") R.string.forgot_heading else R.string.login_heading),
                    29f,
                    true,
                    R.color.primary
                ),
                12
            )
            if (screen == "forgot") add(p, text(getString(R.string.forgot_desc), 15f, false, R.color.muted), 8, 12)
        }
        val name = if (screen == "register")
            field(p, getString(R.string.ui_29)).apply { hint = getString(R.string.name_hint) }
        else
            null
        val email = field(
            p,
            getString(R.string.ui_30),
            type = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        ).apply { hint = "name@example.com" }
        val pass = if (screen != "forgot")
            passwordField(
                p,
                getString(R.string.ui_31),
                if (screen == "register") getString(R.string.ui_38) else getString(R.string.password_hint)
            )
        else
            null
        val repeat = if (screen == "register")
            passwordField(p, getString(R.string.ui_32), getString(R.string.repeat_password_hint))
        else
            null
        if (screen == "login")
            add(
                p,
                small(getString(R.string.ui_34)) { navigate("forgot") }.apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL },
                2
            )
        btn(
            p,
            when (screen) {
                "register" -> getString(R.string.ui_26)
                "forgot" -> getString(R.string.ui_35)
                else -> getString(R.string.ui_36)
            }
        ) {
            val mail = email.text.toString().trim()
            val password = pass?.text?.toString().orEmpty()
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(mail).matches()) {
                email.error = getString(R.string.ui_37)
                return@btn
            }
            if (screen != "forgot" && password.length < 6) {
                pass?.error = getString(R.string.ui_38)
                return@btn
            }
            if (screen == "register" && (name?.text.isNullOrBlank() || password != repeat?.text.toString())) {
                toast(getString(R.string.ui_39))
                return@btn
            }
            val firebase = repo.auth ?: run {
                toast(getString(R.string.ui_40))
                return@btn
            }
            launchAction {
                when (screen) {
                    "forgot" -> {
                        firebase.sendPasswordResetEmail(mail).await()
                        toast(getString(R.string.ui_41))
                        navigate("login")
                    }
                    "register" -> {
                        val result = firebase.createUserWithEmailAndPassword(mail, password).await()
                        result.user?.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(name?.text.toString().trim()).build())?.await()
                        authenticated()
                    }
                    else -> {
                        firebase.signInWithEmailAndPassword(mail, password).await()
                        authenticated()
                    }
                }
            }
        }
        when (screen) {
            "login" -> {
                add(
                    p,
                    small(getString(R.string.no_account)) {
                        vm.registerReturn = "login"
                        navigate("register")
                    },
                    18
                )
                add(p, small(getString(R.string.ui_27)) { enterGuest() })
            }
            "register" -> add(p, small(getString(R.string.has_account)) { navigate("login") }, 18)
            "forgot" -> {
                add(
                    card(p, true),
                    text(getString(R.string.spam_hint), 14f, false, R.color.primary)
                )
                add(p, small(getString(R.string.return_login)) { navigate("login") }, 16)
            }
        }
        if (!repo.configured) {
            val notice = card(p, true)
            add(notice, text(getString(R.string.ui_28), 14f, false, R.color.primary))
        }
    }

    private fun passwordField(p: LinearLayout, label: String, placeholder: String): EditText {
        add(p, text(label, 14f, true, R.color.primary), 12)
        val row = horizontal().apply { setBackgroundResource(R.drawable.bg_card) }
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD

            setSingleLine(true)
            transformationMethod =
                android.text.method.PasswordTransformationMethod.getInstance()
            hint = placeholder
            textSize = 16f
            setTextColor(c(R.color.ink))
            setHintTextColor(c(R.color.muted))
            background = null
            setPadding(dp(12), dp(12), 0, dp(12))
            minHeight = dp(52)
        }
        weight(row, input)
        val eye = ImageButton(this).apply {
            setImageResource(R.drawable.ic_eye)
            setColorFilter(c(R.color.muted))
            setBackgroundResource(android.R.drawable.list_selector_background)
            contentDescription = getString(R.string.ui_33)
        }
        var visible = false
        eye.setOnClickListener {
            visible = !visible
            input.transformationMethod = if (visible) null else android.text.method.PasswordTransformationMethod.getInstance()
            input.setSelection(input.text.length)
            eye.contentDescription = getString(if (visible) R.string.hide_password else R.string.ui_33)
            eye.alpha = if (visible) 1f else .75f
        }
        row.addView(eye, LinearLayout.LayoutParams(dp(48), dp(52)))
        add(p, row, 6)
        return input
    }

    private fun authenticated() {
        repo.prefs.edit().putBoolean("guest_active", false).apply()
        Notifications.sync(this, repo.owner)
        navigate("home")
    }

    // Для гостя используем стандартное приветствие, для аккаунта — имя пользователя.
    private suspend fun home(p: LinearLayout) {
        val userName = repo.auth?.currentUser?.displayName
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: getString(R.string.default_user_name)

        add(
            p,
            text(
                getString(R.string.home_greeting, userName),
                30f,
                true,
                R.color.primary
            ),
            4
        )

        val hero = horizontal().apply {
            background = rounded(c(R.color.primary), 22)
            setPadding(dp(16), dp(18), dp(12), dp(18))
        }
        val words = vertical()
        add(words, text(getString(R.string.home_hero), 23f, true, R.color.on_primary))
        btn(words, getString(R.string.ui_44)) { newPalette() }.apply {
            backgroundTintList = android.content.res.ColorStateList.valueOf(c(R.color.background))
            setTextColor(c(R.color.primary))
            textSize = 14f
        }
        weight(hero, words)
        hero.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.hero_art)
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(dp(108), dp(126)).apply { marginStart = dp(5) }
        )
        add(p, hero, 14)
        section(p, getString(R.string.ui_45))
        val quick = horizontal().apply { gravity = Gravity.TOP }
        quickTile(
            quick,
            R.drawable.ic_pipette,
            getString(R.string.ui_16),
            getString(R.string.ui_46),
            R.color.soft
        ) { openPicker("home") }
        quickTile(
            quick,
            R.drawable.ic_contrast,
            getString(R.string.ui_47),
            "WCAG",
            R.color.peach_soft
        ) {
            vm.contrastReturn = "home"
            navigate("contrast")
        }
        add(p, quick, 10)
        val recent = horizontal()
        weight(recent, text(getString(R.string.ui_49), 20f, true, R.color.primary))
        recent.addView(small(getString(R.string.all_palettes_link)) { navigate("palettes") })
        add(p, recent, 14)
        val entries = repo.dao.palettes(repo.owner)
        val projects = repo.dao.projects(repo.owner).associateBy { it.id }
        if (entries.isEmpty())
            add(card(p), text(getString(R.string.ui_50), 15f, false, R.color.muted))
        else
            entries.take(3).forEach { paletteCard(p, it, projects) }
        if (projects.isNotEmpty()) {
            section(p, getString(R.string.recent_projects))
            projects.values.sortedByDescending { it.modified }.take(2).forEach { project ->
                linkCard(
                    p,
                    R.drawable.ic_folder,
                    project.name,
                    resources.getQuantityString(
                        R.plurals.palette_total,
                        entries.count { it.palette.projectId == project.id },
                        entries.count { it.palette.projectId == project.id }
                    )
                ) {
                    vm.paletteFilter = "projects"
                    vm.projectFilter = project.id
                    navigate("palettes")
                }
            }
        }
    }

    private fun quickTile(
        parent: LinearLayout,
        drawable: Int,
        title: String,
        subtitle: String,
        fill: Int,
        action: () -> Unit
    ) {
        val tile = vertical().apply {
            background = rounded(c(fill), 16)
            setPadding(dp(12), dp(14), dp(12), dp(14))
            minimumHeight = dp(112)
            setOnClickListener { action() }
            isFocusable = true
        }
        tile.addView(icon(drawable, 26))
        add(tile, text(title, 16f, true, R.color.primary), 8)
        add(tile, text(subtitle, 14f, false, R.color.muted), 4)
        parent.addView(
            tile,
            LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (parent.childCount > 0) marginStart = dp(10)
            }
        )
    }

    private fun paletteCard(p: LinearLayout, entry: PaletteWithColors, projects: Map<String, Project>) {
        val box = card(p)
        val row = horizontal()
        val words = vertical()
        add(words, text(entry.palette.name, 17f, true))
        add(
            words,
            text(
                (projects[entry.palette.projectId]?.name ?: getString(R.string.ui_53)) + " · " +
                        resources.getQuantityString(
                            R.plurals.palette_count,
                            entry.hexes.size,
                            entry.hexes.size
                        ),
                13f,
                false,
                R.color.muted
            ),
            3
        )
        weight(row, words)
        val favorite = ImageButton(this).apply {
            setImageResource(if (entry.palette.favorite) R.drawable.ic_star_filled else R.drawable.ic_star)
            setColorFilter(c(R.color.primary))
            setBackgroundResource(android.R.drawable.list_selector_background)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            contentDescription = getString(if (entry.palette.favorite) R.string.ui_65 else R.string.ui_66)
        }
        row.addView(favorite, LinearLayout.LayoutParams(dp(48), dp(48)))
        favorite.setOnClickListener {
            launchAction {
                vm.save(entry.palette.copy(favorite = !entry.palette.favorite), entry.hexes)
                render()
            }
        }
        add(box, row)
        strip(box, entry.hexes)
        box.setOnClickListener {
            vm.selectedId = entry.palette.id
            vm.detailReturn = vm.screen
            navigate("detail")
        }
        words.setOnClickListener {
            vm.selectedId = entry.palette.id
            vm.detailReturn = vm.screen
            navigate("detail")
        }
        box.isFocusable = true
    }

    private suspend fun palettes(p: LinearLayout) {
        val all = repo.dao.palettes(repo.owner)
        val projects = repo.dao.projects(repo.owner)
        val map = projects.associateBy { it.id }
        val tabs = horizontal().apply {
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        listOf(
            "all" to getString(R.string.ui_56),
            "fav" to getString(R.string.ui_54),
            "projects" to getString(R.string.ui_57)
        ).forEach { (key, label) ->
            weight(
                tabs,
                small(label) {
                    vm.paletteFilter = key
                    vm.projectFilter = null
                    render()
                }.apply {
                    textSize = 14f
                    setPadding(dp(2), 0, dp(2), 0)
                    minWidth = 0
                    if (vm.paletteFilter == key) {
                        setBackgroundResource(R.drawable.bg_soft)
                        setTypeface(typeface, Typeface.BOLD)
                    } else
                        setTextColor(c(R.color.muted))
                }
            )
        }
        add(p, tabs, 8)
        val search = EditText(this).apply {
            setSingleLine(true)
            setText(vm.search)
            hint = getString(R.string.ui_55)
            textSize = 16f
            setTextColor(c(R.color.ink))
            setHintTextColor(c(R.color.muted))
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            minHeight = dp(50)
        }
        val searchRow = horizontal().apply {
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(12), 0, 0, 0)
        }
        searchRow.addView(icon(R.drawable.ic_search, 22).apply { setColorFilter(c(R.color.muted)) })
        search.background = null
        weight(searchRow, search)
        add(p, searchRow, 10)
        if (vm.paletteFilter == "projects") {
            val names = listOf(getString(R.string.ui_58)) + projects.map { it.name }
            val spinner = spinner(p, names, projects.indexOfFirst { it.id == vm.projectFilter } + 1)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val next = projects.getOrNull(position - 1)?.id
                    if (vm.projectFilter != next) {
                        vm.projectFilter = next
                        render()
                    }
                }
            }
        }
        val sortRow = horizontal()
        val count = text("", 13f, false, R.color.muted)
        weight(sortRow, count)
        val sort = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf(
                    getString(R.string.ui_59),
                    getString(R.string.ui_60),
                    getString(R.string.ui_61)
                )
            )
            minimumHeight = dp(48)
            setSelection(vm.sort.coerceIn(0, 2))
            contentDescription = getString(R.string.sort_label)
        }
        sortRow.addView(sort, LinearLayout.LayoutParams(dp(132), dp(48)))
        add(p, sortRow, 4)
        val results = vertical()
        add(p, results, 2)

        // Обновляем список с учётом поиска, фильтра и сортировки.
        fun fill() {
            results.removeAllViews()
            var list = all.filter { e ->
                e.palette.name.contains(vm.search, true) && (vm.paletteFilter != "fav" || e.palette.favorite) &&
                        (vm.paletteFilter != "projects" || e.palette.projectId != null) &&
                        (vm.projectFilter == null || e.palette.projectId == vm.projectFilter)
            }
            list = when (vm.sort) {
                1 -> list.sortedBy { it.palette.name.lowercase() }
                2 -> list.sortedBy { it.palette.created }
                else -> list.sortedByDescending { it.palette.modified }
            }
            count.text = resources.getQuantityString(R.plurals.palette_total, list.size, list.size)
            if (list.isEmpty()) add(card(results), text(getString(R.string.ui_62)))
            list.forEach { paletteCard(results, it, map) }
        }
        search.doAfterTextChanged {
            vm.search = it.toString()
            fill()
        }
        sort.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) {}
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                vm.sort = position
                fill()
            }
        }
        fill()
        btn(p, "+ " + getString(R.string.new_palette)) { newPalette() }
    }

    private fun spinner(p: LinearLayout, items: List<String>, index: Int): Spinner =
        Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
            minimumHeight = dp(48)
            setBackgroundResource(R.drawable.bg_card)
            setSelection(index.coerceIn(0, items.lastIndex))
            add(p, this, 6)
        }

    private fun newPalette() {
        vm.editorReturn = vm.screen
        vm.detailReturn = vm.screen
        vm.selectedId = ""
        vm.draft = Palette(owner = repo.owner, name = "")
        vm.draftColors = mutableListOf()
        navigate("editor")
    }

    private suspend fun detail(p: LinearLayout) {
        val entry = repo.dao.palettes(repo.owner).firstOrNull { it.palette.id == vm.selectedId } ?: run {
            navigate("palettes")
            return
        }
        val palette = entry.palette
        add(p, text(palette.name, 26f, true, R.color.primary))
        add(
            p,
            text(
                repo.dao.projects(repo.owner).firstOrNull { it.id == palette.projectId }?.name ?: getString(R.string.ui_53),
                14f,
                false,
                R.color.muted
            ),
            4
        )
        strip(p, entry.hexes, 72)
        section(p, getString(R.string.ui_63))
        val list = card(p)
        entry.hexes.forEach { hex ->
            val row = horizontal()
            row.addView(swatch(hex), LinearLayout.LayoutParams(dp(36), dp(36)))
            val value = text(hex, 16f, true).apply { setPadding(dp(12), 0, 0, 0) }
            weight(row, value)
            row.addView(small(getString(R.string.ui_64)) { copy(hex) })
            add(list, row, 4)
        }
        btn(
            p,
            if (palette.favorite) getString(R.string.ui_65) else getString(R.string.ui_66),
            true
        ) {
            launchAction {
                vm.save(palette.copy(favorite = !palette.favorite), entry.hexes)
                render()
            }
        }
        btn(p, getString(R.string.ui_67)) {
            vm.draft = palette
            vm.draftColors = entry.hexes.toMutableList()
            navigate("editor")
        }
        btn(p, getString(R.string.ui_68), true) { reminderDialog(palette) }
        btn(p, getString(R.string.ui_69), true) {
            AlertDialog.Builder(this).setTitle(getString(R.string.ui_70))
                .setNegativeButton(getString(R.string.ui_71), null)
                .setPositiveButton(getString(R.string.ui_72)) { _, _ ->
                    launchAction {
                        vm.save(palette.copy(deleted = true), emptyList())
                        repo.dao.reminders(repo.owner).filter { it.paletteId == palette.id }.forEach { cancelReminder(it) }
                        navigate("palettes")
                    }
                }
                .show()
        }
    }

    // Сохраняем введённые данные перед переходом на другой экран.
    private fun captureDraft() {
        if (editorName == null || editorProject == null) return
        val d = vm.draft ?: return
        val pos = editorProject?.selectedItemPosition ?: 0
        vm.draft = d.copy(
            name = editorName?.text?.toString() ?: d.name,
            projectId = currentProjects.getOrNull(pos - 1)?.id
        )
    }

    private suspend fun editor(p: LinearLayout) {
        val draft = vm.draft ?: run {
            navigate(vm.editorReturn)
            return
        }
        currentProjects = repo.dao.projects(repo.owner)
        editorName = field(p, getString(R.string.ui_73), draft.name)
        add(p, text(getString(R.string.ui_74), 13f, true, R.color.muted), 12)
        editorProject = spinner(
            p,
            listOf(getString(R.string.ui_53)) + currentProjects.map { it.name },
            currentProjects.indexOfFirst { it.id == draft.projectId } + 1
        )
        btn(p, getString(R.string.ui_75), true) {
            captureDraft()
            val input = EditText(this).apply { hint = getString(R.string.ui_76) }
            val dialog = AlertDialog.Builder(this).setTitle(getString(R.string.ui_77)).setView(input)
                .setNegativeButton(getString(R.string.ui_71), null)
                .setPositiveButton(getString(R.string.ui_78), null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val value = input.text.toString().trim()
                    if (value.isBlank()) {
                        input.error = getString(R.string.ui_79)
                        return@setOnClickListener
                    }
                    launchAction {
                        val pr = repo.addProject(value)
                        vm.draft = vm.draft?.copy(projectId = pr.id)
                        Notifications.sync(this@MainActivity, repo.owner)
                        dialog.dismiss()
                        render()
                    }
                }
            }
            dialog.show()
        }
        section(p, getString(R.string.ui_80))
        if (vm.draftColors.isEmpty())
            add(p, text(getString(R.string.ui_81), 14f, false, R.color.muted))
        else
            strip(p, vm.draftColors, 64)
        vm.draftColors.forEachIndexed { index, hex ->
            val row = horizontal()
            row.addView(swatch(hex), LinearLayout.LayoutParams(dp(38), dp(38)))
            weight(
                row,
                text(hex, 14f).apply {
                    setPadding(dp(8), 0, 0, 0)
                    setOnClickListener {
                        captureDraft()
                        editHex(index, hex)
                    }
                }
            )
            row.addView(small("↑") {
                captureDraft()
                if (index > 0) {
                    java.util.Collections.swap(vm.draftColors, index, index - 1)
                    render()
                }
            })
            row.addView(
                small("↓") {
                    captureDraft()
                    if (index < vm.draftColors.lastIndex) {
                        java.util.Collections.swap(vm.draftColors, index, index + 1)
                        render()
                    }
                }
            )
            row.addView(small("×") {
                captureDraft()
                vm.draftColors.removeAt(index)
                render()
            })
            add(p, row, 4)
        }
        val hex = field(p, getString(R.string.ui_82), "#B692D4")
        btn(p, getString(R.string.ui_83), true) {
            val value = ColorTools.normalize(hex.text.toString())
            if (value == null) {
                hex.error = getString(R.string.ui_84)
                return@btn
            }
            if (vm.draftColors.size >= 12) {
                toast(getString(R.string.ui_85))
                return@btn
            }
            captureDraft()
            vm.draftColors.add(value)
            render()
        }
        btn(p, getString(R.string.ui_86), true) {
            captureDraft()
            openPicker("editor")
        }
        btn(p, getString(R.string.ui_87)) {
            captureDraft()
            val value = vm.draft ?: return@btn
            if (value.name.isBlank()) {
                editorName?.error = getString(R.string.ui_79)
                return@btn
            }
            if (vm.draftColors.isEmpty()) {
                toast(getString(R.string.ui_81))
                return@btn
            }
            launchAction {
                vm.save(value.copy(name = value.name.trim()), vm.draftColors.toList())
                vm.selectedId = value.id
                navigate("detail")
            }
        }
    }

    // Проверяем HEX-код перед изменением цвета в палитре.
    private fun editHex(index: Int, hex: String) {
        val input = EditText(this).apply {
            setText(hex)
            setSingleLine(true)
        }
        val d = AlertDialog.Builder(this).setTitle(getString(R.string.ui_88)).setView(input)
            .setNegativeButton(getString(R.string.ui_71), null)
            .setPositiveButton(getString(R.string.ui_89), null)
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val v = ColorTools.normalize(input.text.toString())
                if (v == null)
                    input.error = getString(R.string.ui_90)
                else {
                    vm.draftColors[index] = v
                    d.dismiss()
                    render()
                }
            }
        }
        d.show()
    }

    private fun tools(p: LinearLayout) {
        val b = ScreenToolsBinding.inflate(layoutInflater, p, false)
        add(p, b.root)
        linkCard(
            b.toolList,
            R.drawable.ic_pipette,
            getString(R.string.ui_16),
            getString(R.string.ui_91)
        ) { openPicker("tools") }
        linkCard(
            b.toolList,
            R.drawable.ic_contrast,
            getString(R.string.contrast_tool),
            getString(R.string.ui_92)
        ) {
            vm.contrastReturn = "tools"
            navigate("contrast")
        }
    }

    private fun openPicker(returnTo: String) {
        vm.pickerReturn = returnTo
        navigate("picker")
    }

    private fun copy(value: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.ui_93), value))
        toast(getString(R.string.ui_94))
    }

    // Связываем цветовую область, HEX-поле и ползунки RGB.
    private fun picker(p: LinearLayout) {
        val preview = swatch(vm.pickerColor)
        p.addView(preview, LinearLayout.LayoutParams(-1, dp(128)).apply { topMargin = dp(8) })
        val plane = ColorPlane(this).apply { contentDescription = getString(R.string.color_plane) }
        p.addView(plane, LinearLayout.LayoutParams(-1, dp(160)).apply { topMargin = dp(12) })
        val hex = field(p, getString(R.string.ui_95), vm.pickerColor)
        val rgb = text("", 16f, true)
        add(p, rgb, 10)
        val sliders = mutableListOf<SeekBar>()
        var updating = false
        fun update(color: String, fromHex: Boolean = false) {
            vm.pickerColor = color
            plane.setColorValue(Color.parseColor(color))
            preview.background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor(color))
            }
            val channels = ColorTools.rgb(color)
            rgb.text = "RGB ${channels.joinToString(", ")}"
            updating = true
            if (!fromHex) hex.setText(color)
            sliders.forEachIndexed { i, v -> v.progress = channels[i] }
            updating = false
        }
        listOf("R", "G", "B").forEachIndexed { i, label ->
            add(p, text(label, 14f, true, R.color.muted), 8)
            val bar = SeekBar(this).apply {
                max = 255
                progress = ColorTools.rgb(vm.pickerColor)[i]
                progressTintList = android.content.res.ColorStateList.valueOf(listOf(Color.RED, Color.GREEN, Color.BLUE)[i])
                contentDescription = label
            }
            sliders.add(bar)
            add(p, bar)
            bar.setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                    override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) {
                        if (!updating && fromUser && sliders.size == 3)
                            update(ColorTools.fromRgb(sliders[0].progress, sliders[1].progress, sliders[2].progress))
                    }
                }
            )
        }
        plane.onColor = { color ->
            update(String.format(Locale.US, "#%06X", color and 0xFFFFFF))
        }
        hex.doAfterTextChanged {
            if (!updating) {
                val v = ColorTools.normalize(it.toString())
                if (v == null) hex.error = getString(R.string.ui_90) else update(v, true)
            }
        }
        update(vm.pickerColor)
        btn(p, getString(R.string.ui_96), true) { copy(vm.pickerColor) }
        btn(p, getString(R.string.ui_97), true) {
            copy("rgb(${ColorTools.rgb(vm.pickerColor).joinToString(", ")})")
        }
        btn(p, getString(R.string.ui_98)) {
            if (vm.pickerReturn != "editor") {
                vm.editorReturn = vm.pickerReturn
                vm.detailReturn = vm.pickerReturn
                vm.selectedId = ""
                vm.draft = Palette(owner = repo.owner, name = "")
                vm.draftColors = mutableListOf()
            }
            if (vm.draftColors.size >= 12) {
                toast(getString(R.string.ui_85))
                return@btn
            }
            vm.draftColors.add(vm.pickerColor)
            navigate("editor")
        }
    }

    private fun contrast(p: LinearLayout) {
        add(p, text(getString(R.string.contrast_desc), 14f, false, R.color.muted), 0, 8)
        val colors = horizontal()
        val aColumn = vertical()
        val bColumn = vertical()
        weight(colors, aColumn)
        colors.addView(bColumn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        add(p, colors)
        fun colorInput(parent: LinearLayout, label: String, value: String): Pair<EditText, View> {
            add(parent, text(label, 14f, true, R.color.primary), 4)
            val row = horizontal().apply {
                setBackgroundResource(R.drawable.bg_card)
                setPadding(dp(10), 0, dp(6), 0)
            }
            val sample = swatch(value)
            row.addView(sample, LinearLayout.LayoutParams(dp(24), dp(24)))
            val edit = EditText(this).apply {
                setSingleLine(true)
                setText(value)
                textSize = 14f
                setTextColor(c(R.color.ink))
                background = null
                setPadding(dp(8), dp(12), 0, dp(12))
                minimumHeight = dp(48)
            }
            weight(row, edit)
            add(parent, row, 6)
            return edit to sample
        }
        val (first, firstSample) = colorInput(aColumn, getString(R.string.contrast_text), vm.textColor)
        val (second, secondSample) = colorInput(bColumn, getString(R.string.contrast_background), vm.backgroundColor)
        add(
            p,
            small(getString(R.string.ui_105)) {
                val old = first.text.toString()
                first.setText(second.text.toString())
                second.setText(old)
            },
            4
        )
        val preview = card(p)
        val previewLabel = text(getString(R.string.preview), 13f, true)
        add(preview, previewLabel)
        val example = text(getString(R.string.preview_heading), 23f, true)
        add(preview, example, 8)
        val sampleText = text(getString(R.string.preview_text), 15f)
        add(preview, sampleText, 4)
        val result = card(p)
        add(
            result,
            text(getString(R.string.contrast_ratio), 13f, false, R.color.muted)
        )
        val summary = horizontal()
        val score = text("—", 32f, true, R.color.primary)
        weight(summary, score)
        val status = centerLabel("", 13f, true).apply {
            maxWidth = dp(124)
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        summary.addView(status, LinearLayout.LayoutParams(-2, -2))
        add(result, summary, 4)
        section(p, getString(R.string.wcag_section))
        val checks = card(p)
        val criteria = listOf(
            "AA · " + getString(R.string.ui_103) to 4.5,
            "AA · " + getString(R.string.ui_104) to 3.0,
            "AAA · " + getString(R.string.ui_103) to 7.0,
            "AAA · " + getString(R.string.ui_104) to 4.5
        )
        val states = criteria.mapIndexed { index, (label, _) ->
            if (index > 0) rowDivider(checks)
            val row = horizontal().apply { minimumHeight = dp(48) }
            weight(row, text(label, 13f))
            val state = text("—", 13f, true, R.color.muted)
            row.addView(state)
            add(checks, row)
            state
        }

        // Проверяем введённые цвета и сравниваем контраст с порогами WCAG.
        fun calculate() {
            val a = ColorTools.normalize(first.text.toString())
            val b = ColorTools.normalize(second.text.toString())
            if (a == null || b == null) {
                score.text = "—"
                status.text = getString(R.string.contrast_invalid)
                status.setTextColor(c(R.color.danger))
                status.background = rounded(c(R.color.danger_soft), 14)
                states.forEach {
                    it.text = "—"
                    it.setTextColor(c(R.color.muted))
                }
                first.error = if (a == null) getString(R.string.ui_90) else null
                second.error = if (b == null) getString(R.string.ui_90) else null
                preview.background = rounded(c(R.color.surface), 16, c(R.color.outline))
                listOf(previewLabel, example, sampleText).forEach { it.setTextColor(c(R.color.ink)) }
                firstSample.background = rounded(
                    if (a == null) c(R.color.surface) else Color.parseColor(a),
                    6,
                    c(R.color.outline)
                )
                secondSample.background = rounded(
                    if (b == null) c(R.color.surface) else Color.parseColor(b),
                    6,
                    c(R.color.outline)
                )
                return
            }
            first.error = null
            second.error = null
            vm.textColor = a
            vm.backgroundColor = b
            val foreground = Color.parseColor(a)
            val background = Color.parseColor(b)
            firstSample.background = rounded(foreground, 6, c(R.color.outline))
            secondSample.background = rounded(background, 6, c(R.color.outline))
            preview.background = rounded(background, 16, c(R.color.outline))
            listOf(previewLabel, example, sampleText).forEach { it.setTextColor(foreground) }
            val ratio = ColorTools.contrast(a, b)
            score.text = String.format(Locale.US, "%.2f:1", kotlin.math.floor(ratio * 100.0) / 100.0)
            val (label, fg, bg) = when {
                ratio >= 7.0 -> Triple(R.string.contrast_excellent, R.color.success, R.color.success_soft)
                ratio >= 4.5 -> Triple(R.string.contrast_good, R.color.success, R.color.success_soft)
                ratio >= 3.0 -> Triple(R.string.contrast_large, R.color.caution, R.color.caution_soft)
                else -> Triple(R.string.contrast_bad, R.color.danger, R.color.danger_soft)
            }
            status.text = getString(label)
            status.setTextColor(c(fg))
            status.background = rounded(c(bg), 14)
            criteria.forEachIndexed { i, (_, minimum) ->
                val passed = ratio >= minimum
                states[i].text = getString(if (passed) R.string.wcag_pass else R.string.wcag_fail)
                states[i].setTextColor(c(if (passed) R.color.success else R.color.danger))
            }
        }
        first.doAfterTextChanged { calculate() }
        second.doAfterTextChanged { calculate() }
        calculate()
    }

    private suspend fun profile(p: LinearLayout) {
        val user = repo.auth?.currentUser
        val entries = repo.dao.palettes(repo.owner)
        val projects = repo.dao.projects(repo.owner)
        val identity = card(p).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val displayName = user?.displayName?.takeIf { it.isNotBlank() } ?: user?.email ?: getString(R.string.ui_107)
        val avatar = FrameLayout(this).apply {
            background = rounded(c(R.color.soft), 48)
            clipToOutline = true
            contentDescription = getString(R.string.photo_title)
            setOnClickListener { avatarDialog() }
        }
        val file = avatarFile()
        val bitmap = if (file.exists()) android.graphics.BitmapFactory.decodeFile(file.path) else null
        if (bitmap != null)
            avatar.addView(
                ImageView(this).apply {
                    setImageBitmap(bitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                },
                FrameLayout.LayoutParams(-1, -1)
            )
        else
            avatar.addView(
                centerLabel(displayName.take(1).uppercase(), 30f, true, R.color.primary),
                FrameLayout.LayoutParams(-1, -1)
            )
        identity.addView(
            avatar,
            LinearLayout.LayoutParams(dp(76), dp(76)).apply {
                gravity = Gravity.CENTER
                topMargin = dp(5)
                bottomMargin = dp(6)
            }
        )
        add(identity, centerLabel(displayName, 24f, true, R.color.primary), 4)
        add(
            identity,
            centerLabel(
                user?.email ?: getString(R.string.guest_storage_hint),
                14f,
                false,
                R.color.muted
            ),
            8
        )
        if (user == null)
            btn(identity, getString(R.string.ui_25), true) {
                vm.authReturn = "profile"
                navigate("login")
            }
        else
            add(
                identity,
                small(getString(R.string.ui_109)) {
                    val input = EditText(this).apply {
                        setText(user.displayName.orEmpty())
                        setSingleLine(true)
                    }
                    AlertDialog.Builder(this).setTitle(R.string.ui_29).setView(input)
                        .setNegativeButton(R.string.ui_71, null)
                        .setPositiveButton(R.string.ui_89) { _, _ ->
                            val value = input.text.toString().trim()
                            if (value.isNotBlank())
                                launchAction {
                                    user.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(value).build()).await()
                                    render()
                                }
                        }
                        .show()
                },
                8
            )
        val stats = horizontal()
        listOf(
            entries.size to getString(R.string.ui_21),
            projects.size to getString(R.string.ui_110),
            entries.count { it.palette.favorite } to getString(R.string.ui_54)
        ).forEach { (n, label) ->
            val item = vertical().apply {
                gravity = Gravity.CENTER
                setPadding(dp(3), dp(13), dp(3), dp(13))
                setBackgroundResource(R.drawable.bg_card)
            }
            add(
                item,
                centerLabel(
                    n.toString(),
                    26f,
                    true,
                    R.color.primary
                )
            )
            add(item, centerLabel(label, 12f, false, R.color.muted), 3)
            stats.addView(
                item,
                LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (stats.childCount > 0) marginStart = dp(8)
                }
            )
        }
        add(p, stats, 12)
        section(p, getString(R.string.account_section))
        val account = card(p)
        if (user != null) {
            val time = repo.prefs.getLong("last_sync_${repo.owner}", 0)
            val syncLabel = if (syncRunning)
                getString(R.string.ui_113)
            else if (time == 0L)
                getString(R.string.ui_114)
            else
                getString(R.string.ui_115) + " " + DateFormat.getDateTimeInstance().format(Date(time))
            accountRow(account, R.drawable.ic_cloud, getString(R.string.ui_111), syncLabel) {
                if (!syncRunning)
                    AlertDialog.Builder(this).setTitle(R.string.ui_111).setMessage(syncLabel)
                        .setNegativeButton(R.string.ui_71, null)
                        .setPositiveButton(R.string.ui_116) { _, _ ->
                            syncRunning = true
                            render()
                            launchAction {
                                try {
                                    repo.sync(user.uid)
                                    toast(getString(R.string.ui_117))
                                } finally {
                                    syncRunning = false
                                    if (vm.screen == "profile") render()
                                }
                            }
                        }
                        .show()
            }
            rowDivider(account)
        }
        accountRow(account, R.drawable.ic_settings, getString(R.string.ui_18)) { navigate("settings") }
        rowDivider(account)
        accountRow(account, R.drawable.ic_info, getString(R.string.about)) { startActivity(Intent(this, AuthorActivity::class.java)) }
        if (user != null) {
            rowDivider(account)
            accountRow(account, R.drawable.ic_mail, getString(R.string.ui_118)) {
                launchAction {
                    repo.auth?.sendPasswordResetEmail(user.email.orEmpty())?.await()
                    toast(getString(R.string.ui_119))
                }
            }
            btn(p, getString(R.string.ui_120), true) {
                AlertDialog.Builder(this).setTitle(R.string.ui_121)
                    .setNegativeButton(R.string.ui_71, null)
                    .setPositiveButton(R.string.ui_122) { _, _ ->
                        repo.auth?.signOut()
                        repo.prefs.edit().putBoolean("guest_active", false).apply()
                        navigate("welcome")
                    }
                    .show()
            }.apply {
                backgroundTintList = android.content.res.ColorStateList.valueOf(c(R.color.background))
                strokeColor = android.content.res.ColorStateList.valueOf(c(R.color.outline))
                strokeWidth = dp(1)
                setTextColor(c(R.color.danger))
            }
        }
    }

    private fun accountRow(
        p: LinearLayout,
        drawable: Int,
        title: String,
        subtitle: String = "",
        action: () -> Unit
    ) {
        val row = horizontal().apply {
            setPadding(0, dp(10), 0, dp(10))
            minimumHeight = dp(60)
            setOnClickListener { action() }
            isFocusable = true
        }
        val picture = icon(drawable, 40).apply {
            setBackgroundResource(R.drawable.bg_soft)
            setPadding(dp(9), dp(9), dp(9), dp(9))
        }
        row.addView(picture)
        val words = vertical().apply { setPadding(dp(12), 0, dp(6), 0) }
        add(words, text(title, 16f, true))
        if (subtitle.isNotBlank()) add(words, text(subtitle, 14f, false, R.color.muted), 4)
        weight(row, words)
        row.addView(icon(R.drawable.ic_chevron, 18))
        add(p, row)
    }

    private fun settings(p: LinearLayout) {
        section(p, getString(R.string.ui_124))
        val themes = card(p)
        val options = listOf(
            Triple(AppCompatDelegate.MODE_NIGHT_NO, R.string.ui_126, R.drawable.theme_light),
            Triple(AppCompatDelegate.MODE_NIGHT_YES, R.string.ui_127, R.drawable.theme_dark),
            Triple(
                AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                R.string.ui_128,
                R.drawable.theme_system
            )
        )
        val selected = repo.prefs.getInt("theme", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        val current = options.firstOrNull { it.first == selected } ?: options.last()
        accountRow(
            themes,
            R.drawable.ic_moon,
            getString(R.string.ui_125),
            getString(current.second)
        ) {
            vm.themeExpanded = !vm.themeExpanded
            render()
        }
        if (vm.themeExpanded) {
            rowDivider(themes)
            val choices = horizontal()
            options.forEach { (mode, label, drawable) ->
                val tile = vertical().apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(8), dp(4), dp(6))
                    isSelected = mode == selected
                    background = rounded(
                        c(R.color.surface),
                        10,
                        if (mode == selected) c(R.color.primary) else c(R.color.outline)
                    )
                    contentDescription = getString(label)
                    setOnClickListener {
                        repo.prefs.edit().putInt("theme", mode).apply()
                        AppCompatDelegate.setDefaultNightMode(mode)
                        render()
                    }
                }
                val image = ImageView(this).apply {
                    setImageResource(drawable)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                tile.addView(image, LinearLayout.LayoutParams(-1, dp(46)))
                add(
                    tile,
                    centerLabel(
                        getString(label),
                        11f,
                        mode == selected,
                        if (mode == selected) R.color.primary else R.color.muted
                    ),
                    6
                )
                choices.addView(
                    tile,
                    LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (choices.childCount > 0) marginStart = dp(6)
                    }
                )
            }
            add(themes, choices, 10)
        }
        section(p, getString(R.string.ui_19))
        linkCard(p, R.drawable.ic_bell, getString(R.string.ui_129)) { navigate("notifications") }
        section(p, getString(R.string.ui_130))
        linkCard(
            p,
            R.drawable.ic_info,
            getString(R.string.about),
            getString(R.string.ui_131)
        ) { startActivity(Intent(this, AuthorActivity::class.java)) }
    }

    private fun askPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !Notifications.permitted(this))
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun toggle(
        p: LinearLayout,
        label: String,
        key: String,
        default: Boolean,
        action: () -> Unit = {}
    ) {
        val item = MaterialSwitch(this).apply {
            text = label
            isChecked = repo.prefs.getBoolean(key, default)
            minHeight = dp(52)
            setOnCheckedChangeListener { _, checked ->
                repo.prefs.edit().putBoolean(key, checked).apply()
                if (checked) askPermission()
                action()
            }
        }
        add(p, item)
    }

    // Подписываемся только на включённые категории push-уведомлений.
    private fun updateTopics() {
        if (!repo.configured) return
        launchAction {
            val messaging = FirebaseMessaging.getInstance()
            val on = repo.prefs.getBoolean("notifications", true)
            listOf("tips", "news").forEach { key ->
                if (on && repo.prefs.getBoolean(key, false))
                    messaging.subscribeToTopic("pocket_$key").await()
                else
                    messaging.unsubscribeFromTopic("pocket_$key").await()
            }
        }
    }

    private suspend fun notifications(p: LinearLayout) {
        add(
            card(p, true),
            text(getString(R.string.ui_132), 14f, false, R.color.primary)
        )
        val general = card(p)
        toggle(general, getString(R.string.ui_133), "notifications", true) { updateTopics() }
        btn(general, getString(R.string.ui_134), true) { askPermission() }
        section(p, getString(R.string.ui_135))
        val push = card(p)
        toggle(push, getString(R.string.ui_136), "tips", false) { updateTopics() }
        toggle(push, getString(R.string.news), "news", false) { updateTopics() }
        if (!repo.configured) add(push, text(getString(R.string.ui_137), 13f, false, R.color.muted))
        section(p, getString(R.string.ui_138))
        val local = card(p)
        toggle(local, getString(R.string.ui_139), "reminders", true)
        btn(local, getString(R.string.ui_140), true) {
            launchAction {
                val list = repo.dao.palettes(repo.owner)
                if (list.isEmpty()) {
                    toast(getString(R.string.ui_141))
                    return@launchAction
                }
                AlertDialog.Builder(this@MainActivity).setTitle(getString(R.string.ui_142))
                    .setItems(list.map { it.palette.name }.toTypedArray()) { _, index -> reminderDialog(list[index].palette) }
                    .show()
            }
        }
        val reminders = repo.dao.reminders(repo.owner)
        if (reminders.isEmpty()) add(local, text(getString(R.string.ui_143), 13f, false, R.color.muted), 8)
        reminders.forEach { r ->
            val row = horizontal()
            weight(
                row,
                text(r.title + "\n" + DateFormat.getDateTimeInstance().format(Date(r.time)), 14f)
            )
            row.addView(small("×") { launchAction {
                cancelReminder(r)
                render()
            } }.apply { contentDescription = getString(R.string.ui_144) })
            add(local, row, 8)
        }
    }

    private suspend fun cancelReminder(r: Reminder) {
        repo.dao.deleteReminder(r.id)
        WorkManager.getInstance(this).cancelUniqueWork("reminder_${r.id}")
    }

    // Выбираем дату и время и планируем локальное напоминание.
    private fun reminderDialog(palette: Palette) {
        askPermission()
        val now = Calendar.getInstance()
        val date = Calendar.getInstance()
        DatePickerDialog(
            this,
            { _, y, m, d ->
                date.set(y, m, d)
                TimePickerDialog(
                    this,
                    { _, h, min ->
                        date.set(Calendar.HOUR_OF_DAY, h)
                        date.set(Calendar.MINUTE, min)
                        date.set(Calendar.SECOND, 0)
                        date.set(Calendar.MILLISECOND, 0)
                        if (date.timeInMillis <= System.currentTimeMillis()) {
                            toast(getString(R.string.ui_145))
                            return@TimePickerDialog
                        }
                        launchAction {
                            val reminder = Reminder(
                                owner = repo.owner,
                                paletteId = palette.id,
                                title = getString(R.string.ui_146) + " " + palette.name,
                                time = date.timeInMillis
                            )
                            repo.dao.insertReminder(reminder)
                            Notifications.schedule(this@MainActivity, reminder.id, reminder.time)
                            toast(getString(R.string.ui_147))
                            if (vm.screen == "notifications") render()
                        }
                    },
                    now.get(Calendar.HOUR_OF_DAY),
                    now.get(Calendar.MINUTE),
                    true
                ).show()
            },
            now.get(Calendar.YEAR),
            now.get(Calendar.MONTH),
            now.get(Calendar.DAY_OF_MONTH)
        ).apply { datePicker.minDate = System.currentTimeMillis() }.show()
    }
}
