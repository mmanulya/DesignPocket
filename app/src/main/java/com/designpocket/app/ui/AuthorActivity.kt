package com.designpocket.app.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.designpocket.app.databinding.ActivityAuthorBinding

class AuthorActivity : AppCompatActivity() {

    private var _binding: ActivityAuthorBinding? = null
    private val binding get() = requireNotNull(_binding)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        _binding = ActivityAuthorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.backArrow.setColorFilter(
            androidx.core.content.ContextCompat.getColor(
                this,
                com.designpocket.app.R.color.primary
            )
        )

        binding.backArrow.setOnClickListener {
            finish()
        }

        binding.backButton.setOnClickListener {
            finish()
        }
    }

    override fun onDestroy() {
        _binding = null
        super.onDestroy()
    }
}