package io.github.littlemiaoo.passkeyswitch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComponentIdTest {
    @Test fun parseFullForm() = assertEquals(ComponentId("com.a", "com.a.Svc"), ComponentId.parse("com.a/com.a.Svc"))

    @Test fun parseShortFormExpandsLeadingDot() =
        assertEquals(ComponentId("com.a", "com.a.Svc"), ComponentId.parse("com.a/.Svc"))

    @Test fun parseRejectsMalformed() {
        assertNull(ComponentId.parse("noslash"))
        assertNull(ComponentId.parse(""))
        assertNull(ComponentId.parse("null"))
    }

    @Test fun flattenIsFullForm() = assertEquals("com.a/com.a.Svc", ComponentId("com.a", "com.a.Svc").flatten())

    @Test fun componentsIgnoreEmptyAndNullTokens() =
        assertEquals(setOf(ComponentId("com.a", "com.a.S")), SettingValue.Present("com.a/.S::null:").components())

    @Test fun componentsDedupeShortAndFullForms() =
        assertEquals(1, SettingValue.Present("com.a/.S:com.a/com.a.S").components().size)

    @Test fun unsetAndEmptyHaveNoComponents() {
        assertTrue(SettingValue.Unset.components().isEmpty())
        assertTrue(SettingValue.Present("").components().isEmpty())
    }

    @Test fun tokensKeepOriginalSpellingAndOrder() =
        assertEquals(listOf("b.b/.T", "com.a/.S"), SettingValue.Present("b.b/.T::com.a/.S:null").tokens())
}
