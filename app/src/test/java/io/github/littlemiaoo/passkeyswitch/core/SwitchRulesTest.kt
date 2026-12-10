package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Unset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchRulesTest {
    private val autofill = Present("com.onepassword.android/com.onepassword.android.Autofill")
    private val base = CredentialSnapshot(Present(X.flatten()), Present(X.flatten()), autofill)

    @Test fun planAppendsTargetKeepingOriginalTokens() {
        val current = base.copy(enabled = Present("com.xiaomi.passkey/.ProviderService"))
        assertEquals(
            Present("com.xiaomi.passkey/.ProviderService:" + OP.flatten()),
            planSwitch(current, OP).enabled,
        )
    }

    @Test fun planSkipsEnabledWhenTargetAlreadyEnabled() {
        val current = base.copy(enabled = Present(X.flatten() + ":com.onepassword.android/.CredentialService"))
        assertNull(planSwitch(current, OP).enabled)
    }

    @Test fun planSkipsPrimaryWhenAlreadyPrimary() =
        assertNull(planSwitch(base.copy(primary = Present(OP.flatten())), OP).primary)

    @Test fun planFromUnsetCreatesSingleEntry() {
        val plan = planSwitch(CredentialSnapshot(Unset, Unset, Unset), OP)
        assertEquals(Present(OP.flatten()), plan.enabled)
        assertEquals(Present(OP.flatten()), plan.primary)
    }

    @Test fun switchMatchIgnoresOrderAndShortForm() {
        val actual = CredentialSnapshot(
            Present("com.onepassword.android/.CredentialService:" + X.flatten()), Present(OP.flatten()), autofill,
        )
        assertTrue(matchesSwitch(actual, base, OP))
    }

    @Test fun switchMismatchWhenOriginalProviderDropped() {
        val actual = CredentialSnapshot(Present(OP.flatten()), Present(OP.flatten()), autofill)
        assertFalse(matchesSwitch(actual, base, OP))
    }

    @Test fun restoreMatchDistinguishesUnsetFromEmpty() {
        val backup = base.copy(enabled = Unset)
        assertFalse(matchesRestore(base.copy(enabled = Present("")), backup))
        assertTrue(matchesRestore(base.copy(enabled = Unset), backup))
    }
}
