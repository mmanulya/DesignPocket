package com.designpocket.app

import com.designpocket.app.domain.ColorTools
import org.junit.Assert.*
import org.junit.Test

class ColorToolsTest {

    // Проверка корректных и некорректных HEX-кодов
    @Test
    fun normalizesHex() {
        assertEquals("#ABCDEF", ColorTools.normalize(" abcdef "))
        assertNull(ColorTools.normalize("#GGHHII"))
        assertNull(ColorTools.normalize("123"))
        assertNull(ColorTools.normalize(""))
    }

    // Проверка преобразования HEX и RGB
    @Test
    fun convertsRgb() {
        assertEquals(
            listOf(182, 146, 212),
            ColorTools.rgb("#B692D4")
        )

        assertEquals(
            "#B692D4",
            ColorTools.fromRgb(182, 146, 212)
        )
    }

    // Проверка минимального и максимального контраста
    @Test
    fun contrastLimits() {
        assertEquals(
            21.0,
            ColorTools.contrast("#000000", "#FFFFFF"),
            0.00001
        )

        assertEquals(
            1.0,
            ColorTools.contrast("#123456", "#123456"),
            0.00001
        )
    }

    // Проверка контраста при изменении порядка цветов
    @Test
    fun contrastSymmetric() {
        assertEquals(
            ColorTools.contrast("#4A1F63", "#FFF9F2"),
            ColorTools.contrast("#FFF9F2", "#4A1F63"),
            0.00001
        )
    }

    // Проверка граничного значения WCAG AA для обычного текста
    @Test
    fun aaBoundary() {
        assertTrue(
            ColorTools.contrast("#767676", "#FFFFFF") >= 4.5
        )

        assertTrue(
            ColorTools.contrast("#777777", "#FFFFFF") < 4.5
        )
    }
}