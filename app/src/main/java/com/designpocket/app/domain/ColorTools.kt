package com.designpocket.app.domain

import kotlin.math.pow

object ColorTools {

    // Проверка и приведение HEX-кода к единому формату
    fun normalize(input: String): String? {
        val value = input.trim().removePrefix("#").uppercase()

        return if (value.matches(Regex("[0-9A-F]{6}"))) {
            "#$value"
        } else {
            null
        }
    }

    // Преобразование HEX в RGB
    fun rgb(hex: String): List<Int> {
        val color = requireNotNull(normalize(hex)).removePrefix("#")

        return listOf(
            color.substring(0, 2),
            color.substring(2, 4),
            color.substring(4, 6)
        ).map { it.toInt(16) }
    }

    // Преобразование RGB в HEX
    fun fromRgb(red: Int, green: Int, blue: Int): String =
        "#%02X%02X%02X".format(
            red.coerceIn(0, 255),
            green.coerceIn(0, 255),
            blue.coerceIn(0, 255)
        )

    // Расчёт относительной яркости цвета по формуле WCAG
    fun luminance(hex: String): Double {
        val channels = rgb(hex)
            .map { it / 255.0 }
            .map {
                if (it <= 0.04045) {
                    it / 12.92
                } else {
                    ((it + 0.055) / 1.055).pow(2.4)
                }
            }

        return 0.2126 * channels[0] +
                0.7152 * channels[1] +
                0.0722 * channels[2]
    }

    // Расчёт коэффициента контрастности двух цветов
    fun contrast(first: String, second: String): Double {
        val a = luminance(first)
        val b = luminance(second)

        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }
}