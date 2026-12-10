package com.designpocket.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.designpocket.app.data.*
import com.designpocket.app.work.Notifications

class PocketViewModel(app: Application) : AndroidViewModel(app) {

    val repo = PocketRepository(app)

    var screen = "welcome"

    // Состояние редактора палитры
    var draft: Palette? = null
    var draftColors = mutableListOf<String>()
    var selectedId = ""

    // Цвета для подбора и проверки контрастности
    var pickerColor = "#B692D4"
    var textColor = "#1F1F1F"
    var backgroundColor = "#FFFFFF"

    // Экраны для возврата при навигации
    var pickerReturn = "tools"
    var contrastReturn = "tools"
    var detailReturn = "palettes"
    var editorReturn = "palettes"
    var authReturn = "welcome"
    var registerReturn = "welcome"

    var themeExpanded = true

    // Поиск, фильтрация и сортировка палитр
    var paletteFilter = "all"
    var projectFilter: String? = null
    var search = ""
    var sort = 0

    // Сохранение палитры и запуск облачной синхронизации
    suspend fun save(palette: Palette, colors: List<String>) {
        repo.dao.savePalette(
            palette.copy(
                modified = maxOf(
                    System.currentTimeMillis(),
                    palette.modified + 1
                )
            ),
            colors
        )

        Notifications.sync(getApplication(), repo.owner)
    }
}