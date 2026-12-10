package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Unset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey.AUTOFILL
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey.ENABLED
import io.github.littlemiaoo.passkeyswitch.core.CredentialKey.PRIMARY
import org.junit.Test

class ChangeRulesTest {
    private val autofill = Present("com.onepassword.android/com.onepassword.android.Autofill")
    private val base = CredentialSnapshot(Present(X.flatten()), Present(X.flatten()), autofill)

    @Test fun passkeyChangeAppendsTargetAndSetsPrimary() {
        val current = CredentialSnapshot(Present("com.xiaomi.passkey/.ProviderService"), Present(X.flatten()), Unset)
        val record = planChange(current, ChangeTarget(passkey = OP))
        assertEquals(ChangeKind.PASSKEY, record.kind)
        assertEquals(
            listOf(
                KeyChange(ENABLED, current.enabled, Present("com.xiaomi.passkey/.ProviderService:" + OP.flatten()), Match.INCLUDES),
                KeyChange(PRIMARY, current.primary, Present(OP.flatten()), Match.SAME),
            ),
            record.changes,
        )
    }

    @Test fun satisfiedKeysAreNotPlanned() {
        val current = CredentialSnapshot(Present(X.flatten() + ":" + OP.flatten()), Present(OP.flatten()), Present("com.onepassword.android/.Autofill"))
        assertTrue(planChange(current, ChangeTarget(passkey = OP, autofill = OP_AF)).changes.isEmpty())
    }

    @Test fun unifyWritesPasskeyKeysBeforeAutofill() {
        val record = planChange(CredentialSnapshot(Unset, Unset, Unset), ChangeTarget(OP, OP_AF))
        assertEquals(ChangeKind.UNIFY, record.kind)
        assertEquals(listOf(ENABLED, PRIMARY, AUTOFILL), record.changes.map { it.key })
        assertEquals(KeyChange(AUTOFILL, Unset, Present(OP_AF.flatten()), Match.SAME), record.changes.last())
    }

    @Test fun autofillOnlyChangeHasAutofillKind() {
        val record = planChange(CredentialSnapshot(Unset, Unset, Unset), ChangeTarget(autofill = OP_AF))
        assertEquals(ChangeKind.AUTOFILL, record.kind)
        assertEquals(listOf(AUTOFILL), record.changes.map { it.key })
    }

    @Test fun sameMatchTreatsShortAndFullFormAsEqual() {
        assertTrue(matches(Present("com.onepassword.android/.Autofill"), Present(OP_AF.flatten()), Match.SAME))
    }

    @Test fun sameMatchDistinguishesUnsetAndEmpty() {
        assertFalse(matches(Unset, Present(""), Match.SAME))
        assertFalse(matches(Present("null"), Present(""), Match.SAME))
        assertFalse(matches(Present("null"), Unset, Match.SAME))
        assertTrue(matches(Present(""), Present(""), Match.SAME))
        assertTrue(matches(Unset, Unset, Match.SAME))
    }

    @Test fun includesMatchAllowsExtraEntries() {
        assertTrue(matches(Present("${X.flatten()}:${OP.flatten()}:${BW.flatten()}"), Present("${X.flatten()}:${OP.flatten()}"), Match.INCLUDES))
        assertFalse(matches(Present(OP.flatten()), Present("${X.flatten()}:${OP.flatten()}"), Match.INCLUDES))
    }

    @Test fun reachedAfterChecksOnlyInvolvedKeys() {
        val record = ChangeRecord(ChangeKind.AUTOFILL, listOf(KeyChange(AUTOFILL, Unset, Present(OP_AF.flatten()), Match.SAME)))
        assertTrue(record.reachedAfter(CredentialSnapshot(Present("whatever"), Present(BW.flatten()), Present(OP_AF.flatten()))))
        assertFalse(record.reachedAfter(CredentialSnapshot(Unset, Unset, Unset)))
    }

    @Test fun stillBeforeIsFalseWhenBeforeIsUnknown() {
        val record = ChangeRecord(ChangeKind.RESTORE, listOf(KeyChange(PRIMARY, null, Present(X.flatten()), Match.SAME)))
        assertFalse(record.stillBefore(CredentialSnapshot(Unset, Present(X.flatten()), Unset)))
        assertFalse(record.canRevert)
    }

    @Test fun planBackToWritesBeforeValuesVerbatim() {
        val oldEnabled = Present("gone.pkg/.Old:${X.flatten()}")
        val current = CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}"), Present(OP.flatten()), Unset)
        val record = ChangeRecord(
            ChangeKind.PASSKEY,
            listOf(
                KeyChange(ENABLED, oldEnabled, current.enabled, Match.SAME),
                KeyChange(PRIMARY, current.primary, Present(OP.flatten()), Match.SAME),
            ),
            createdBackup = true,
        )
        val back = planBackTo(current, record, ChangeKind.UNDO)
        assertEquals(ChangeKind.UNDO, back.kind)
        assertEquals(listOf(ENABLED, PRIMARY), back.changes.map { it.key })
        assertEquals(listOf(ENABLED), back.writes.map { it.key })
        val enabled = back.changes.first()
        assertEquals(oldEnabled, enabled.after)
        assertEquals(current.enabled, enabled.before)
        assertEquals(Match.SAME, enabled.match)
        assertEquals(record.createdBackup, back.createdBackup)
    }

    @Test fun onlyUserChangesDropTheirBackupWhenNothingChanged() {
        assertEquals(
            listOf(true, true, true, false, false, false),
            ChangeKind.entries.map { ChangeRecord(it, emptyList(), createdBackup = true).dropsBackupIfNothingChanged },
        )
        assertFalse(ChangeRecord(ChangeKind.PASSKEY, emptyList()).dropsBackupIfNothingChanged)
    }

    @Test fun planBackToRequiresKnownBefore() {
        val record = ChangeRecord(ChangeKind.RESTORE, listOf(KeyChange(PRIMARY, null, Present(X.flatten()), Match.SAME)))
        try {
            planBackTo(base, record, ChangeKind.REVERT)
            org.junit.Assert.fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
        }
    }

    @Test fun restoreRowsWhenOnlyAutofillChanged() {
        val backup = base.copy(autofill = Unset)
        val rows = restoreRows(base, backup)
        assertEquals(listOf(ENABLED, PRIMARY, AUTOFILL), rows.map { it.key })
        assertEquals(listOf(false, false, true), rows.map { it.changes })
        val record = planRestore(base, backup)
        assertEquals(ChangeKind.RESTORE, record.kind)
        assertEquals(3, record.changes.size)
        assertEquals(listOf(AUTOFILL), record.writes.map { it.key })
    }

    @Test fun writesSkipKeysAlreadyAtTarget() {
        val atTarget = KeyChange(PRIMARY, Present("com.onepassword.android/.CredentialService"), Present(OP.flatten()), Match.SAME)
        val unknown = KeyChange(ENABLED, null, Present(OP.flatten()), Match.SAME)
        val record = ChangeRecord(ChangeKind.RESTORE, listOf(atTarget, unknown))
        assertEquals(listOf(unknown), record.writes)
    }

    @Test fun settledRecordUsesReadbackWithSameMatch() {
        val record = ChangeRecord(
            ChangeKind.PASSKEY,
            listOf(KeyChange(ENABLED, Present(X.flatten()), Present("${X.flatten()}:${OP.flatten()}"), Match.INCLUDES)),
        )
        val settled = record.settledAt(CredentialSnapshot(Present("${OP.flatten()}:${X.flatten()}"), Unset, Unset))
        val change = settled.changes.single()
        assertEquals(Present("${OP.flatten()}:${X.flatten()}"), change.after)
        assertEquals(Match.SAME, change.match)
        assertFalse(settled.reachedAfter(CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}:${BW.flatten()}"), Unset, Unset)))
        assertTrue(settled.reachedAfter(CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}"), Unset, Unset)))
    }
}
