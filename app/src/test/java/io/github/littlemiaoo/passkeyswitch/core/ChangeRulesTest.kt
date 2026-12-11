package io.github.littlemiaoo.passkeyswitch.core

import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Present
import io.github.littlemiaoo.passkeyswitch.core.SettingValue.Unset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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

    @Test fun satisfiedKeysAreVerifiedButNotWritten() {
        val current = CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}"), Present(X.flatten()), Present(OP_AF.flatten()))
        val r = planChange(current, ChangeTarget(OP, OP_AF))
        assertEquals(listOf(ENABLED, PRIMARY, AUTOFILL), r.changes.map { it.key })
        assertEquals(listOf(PRIMARY), r.writes.map { it.key })
        assertEquals(KeyChange(ENABLED, current.enabled, current.enabled, Match.INCLUDES), r.changes[0])
    }

    @Test fun settledRecordKeepsOnlyWrittenKeys() {
        val current = CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}"), Present(X.flatten()), Present(OP_AF.flatten()))
        val after = current.copy(primary = Present(OP.flatten()))
        assertEquals(listOf(PRIMARY), planChange(current, ChangeTarget(OP, OP_AF)).settledAt(after).changes.map { it.key })
    }

    @Test fun planBackToCoversOnlyWrittenKeys() {
        val current = CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}"), Present(X.flatten()), Present(OP_AF.flatten()))
        val record = planChange(current, ChangeTarget(OP, OP_AF))           // 只写 PRIMARY
        val now = current.copy(primary = Present(OP.flatten()), autofill = Present(BW_AF.flatten()))
        assertEquals(listOf(PRIMARY), planBackTo(now, record, ChangeKind.REVERT).changes.map { it.key })
    }

    @Test fun noneMatchAcceptsUnsetAndEmptyOnly() {
        assertTrue(matches(Unset, PRIMARY_NONE, Match.NONE))
        assertTrue(matches(Present(""), PRIMARY_NONE, Match.NONE))
        assertFalse(matches(Present(OP.flatten()), PRIMARY_NONE, Match.NONE))
    }

    @Test fun clearPrimaryPlansOnlyPrimary() {
        val r = planChange(base, ChangeTarget(clearPrimary = true))
        assertEquals(ChangeKind.PASSKEY, r.kind)
        assertEquals(listOf(KeyChange(PRIMARY, base.primary, PRIMARY_NONE, Match.NONE)), r.changes)
    }

    @Test fun clearAutofillPlansOnlyAutofill() {
        val r = planChange(base, ChangeTarget(clearAutofill = true))
        assertEquals(ChangeKind.AUTOFILL, r.kind)
        assertEquals(listOf(KeyChange(AUTOFILL, base.autofill, Unset, Match.NONE)), r.changes)
    }

    @Test fun clearWhenAlreadyNoneWritesNothing() {
        assertTrue(planChange(base.copy(primary = Present("")), ChangeTarget(clearPrimary = true)).writes.isEmpty())
        assertTrue(planChange(base.copy(autofill = Unset), ChangeTarget(clearAutofill = true)).writes.isEmpty())
    }

    @Test fun targetCannotSetAndClearTheSameSide() {
        assertThrows(IllegalArgumentException::class.java) { ChangeTarget(passkey = OP, clearPrimary = true) }
        assertThrows(IllegalArgumentException::class.java) { ChangeTarget(autofill = OP_AF, clearAutofill = true) }
        assertThrows(IllegalArgumentException::class.java) { ChangeTarget() }
    }

    @Test fun restoreStillWritesUnsetOverEmpty() {
        val backup = base.copy(primary = Unset)
        val r = planRestore(base.copy(primary = Present("")), backup)
        assertEquals(listOf(PRIMARY), r.writes.map { it.key })
        assertEquals(Unset, r.writes.single().after)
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

    // 占位值和空串不能算相同，否则撤销时不会写回占位值
    @Test fun sameMatchComparesRawWhenNeitherSideHasComponents() {
        assertFalse(restoredSame(Present(""), Present("credential-provider")))
        assertFalse(restoredSame(Present("credential-provider"), Present("")))
        assertTrue(restoredSame(Present("credential-provider"), Present("credential-provider")))
        // 有组件时，短写法和完整写法算相同
        assertTrue(restoredSame(Present("com.onepassword.android/.Autofill"), Present(OP_AF.flatten())))
        val placeholder = base.copy(autofill = Present("credential-provider"))
        assertTrue(restoreRows(base.copy(autofill = Present("")), placeholder)[2].changes)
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
        // PRIMARY 起初已满足，原记录没写过它
        assertEquals(listOf(ENABLED), back.changes.map { it.key })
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

    @Test fun togglesPlanKeepsOtherTokensAndAppendsEnabled() {
        val current = CredentialSnapshot(Present("com.xiaomi.passkey/.ProviderService:garbage:${OP.flatten()}"), Present(X.flatten()), Unset)
        val record = planChange(current, ChangeTarget(enable = setOf(BW), disable = setOf(OP)))
        assertEquals(ChangeKind.PASSKEY, record.kind)
        assertEquals(
            listOf(
                KeyChange(
                    ENABLED,
                    current.enabled,
                    Present("com.xiaomi.passkey/.ProviderService:garbage:${BW.flatten()}"),
                    Match.TOGGLES,
                    turnOn = setOf(BW),
                    turnOff = setOf(OP),
                ),
            ),
            record.changes,
        )
    }

    @Test fun togglesRemoveEveryFormOfDisabledComponent() {
        val current = base.copy(enabled = Present("com.onepassword.android/.CredentialService:${X.flatten()}:${OP.flatten()}"))
        val record = planChange(current, ChangeTarget(disable = setOf(OP)))
        assertEquals(Present(X.flatten()), record.changes.single().after)
    }

    @Test fun togglesFromUnsetAndToEmpty() {
        assertEquals(
            Present(OP.flatten()),
            planChange(base.copy(enabled = Unset), ChangeTarget(enable = setOf(OP))).changes.single().after,
        )
        assertEquals(
            Present(""),
            planChange(base.copy(enabled = Present(OP.flatten())), ChangeTarget(disable = setOf(OP))).changes.single().after,
        )
    }

    @Test fun togglesKeepPrimaryEntryVerbatim() {
        val current = CredentialSnapshot(
            Present("com.xiaomi.passkey/.ProviderService:${OP.flatten()}"),
            Present("com.xiaomi.passkey/.ProviderService"),
            Unset,
        )
        val record = planChange(current, ChangeTarget(disable = setOf(OP)))
        assertEquals(Present("com.xiaomi.passkey/.ProviderService"), record.changes.single().after)
    }

    @Test fun togglesAlreadySatisfiedWritesNothing() {
        val current = base.copy(enabled = Present("${X.flatten()}:${OP.flatten()}"))
        assertTrue(planChange(current, ChangeTarget(enable = setOf(OP), disable = setOf(BW))).writes.isEmpty())
    }

    @Test fun togglesMatchChecksOnlyToggledComponents() {
        val x = X.flatten()
        val op = OP.flatten()
        val bw = BW.flatten()
        val change = KeyChange(ENABLED, Present("$x:$op"), Present("$x:$bw"), Match.TOGGLES, turnOn = setOf(BW), turnOff = setOf(OP))
        assertTrue(change.metBy(Present("$bw:$x:extra.pkg/.S")))
        assertTrue(change.metBy(Present("com.x8bit.bitwarden/.CredentialProviderService:$x")))
        assertFalse(change.metBy(Present(x)))
        assertFalse(change.metBy(Present("$x:$bw:$op")))
        assertThrows(IllegalStateException::class.java) { matches(Present(x), Present(x), Match.TOGGLES) }
    }

    // 核对以记录里存的两组组件为准，不由前后列表反推
    @Test fun togglesCheckUsesStoredIntent() {
        val current = base.copy(enabled = Present("${X.flatten()}:${BW.flatten()}:${OP.flatten()}"))
        val record = planChange(current, ChangeTarget(enable = setOf(BW), disable = setOf(OP)))
        assertEquals(setOf(BW), record.changes.single { it.key == ENABLED }.turnOn)
        assertFalse(record.reachedAfter(CredentialSnapshot(Present(X.flatten()), Present(X.flatten()), autofill)))
    }

    @Test fun targetRejectsTogglesMixedWithOtherSides() {
        assertThrows(IllegalArgumentException::class.java) { ChangeTarget(passkey = OP, enable = setOf(BW)) }
        assertThrows(IllegalArgumentException::class.java) { ChangeTarget(clearPrimary = true, disable = setOf(BW)) }
        assertThrows(IllegalArgumentException::class.java) { ChangeTarget(enable = setOf(BW), disable = setOf(BW)) }
    }

    @Test fun settledTogglesRecordIsStrict() {
        val current = base.copy(enabled = Present("${X.flatten()}:${OP.flatten()}"))
        val record = planChange(current, ChangeTarget(enable = setOf(BW), disable = setOf(OP)))
        val actual = current.copy(enabled = Present("${BW.flatten()}:${X.flatten()}"))
        val settled = record.settledAt(actual).changes.single()
        assertEquals(Match.SAME, settled.match)
        assertEquals(actual.enabled, settled.after)
        assertTrue(settled.turnOn.isEmpty())
        assertTrue(settled.turnOff.isEmpty())
    }

    @Test fun dropsPrimaryOnlyWhenPrimaryLosesEnablement() {
        val current = CredentialSnapshot(Present("${X.flatten()}:${OP.flatten()}"), Present(OP.flatten()), autofill)
        fun back(vararg changes: KeyChange) = ChangeRecord(ChangeKind.UNDO, changes.toList())
        val enabledBack = KeyChange(ENABLED, current.enabled, Present(X.flatten()), Match.SAME)
        val primaryBack = KeyChange(PRIMARY, current.primary, Present(X.flatten()), Match.SAME)
        assertTrue(dropsPrimary(current, back(enabledBack)))
        assertFalse(dropsPrimary(current, back(enabledBack, primaryBack)))
        assertFalse(dropsPrimary(current.copy(primary = Present("")), back(enabledBack)))
        // OP 本来就不在启用列表里，写回不会让它失效
        assertFalse(dropsPrimary(current.copy(enabled = Present(X.flatten())), back(enabledBack)))
        assertFalse(dropsPrimary(current, back(primaryBack)))
    }
}
