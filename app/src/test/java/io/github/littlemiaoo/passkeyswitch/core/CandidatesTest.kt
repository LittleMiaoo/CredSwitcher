package io.github.littlemiaoo.passkeyswitch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class CandidatesTest {
    private val kpProvider = ComponentId("com.kunzisoft.keepass.libre", "com.kunzisoft.keepass.credentialprovider.passkey.PasskeyProviderService")
    private val kpAutofill = ComponentId("com.kunzisoft.keepass.libre", "com.kunzisoft.keepass.credentialprovider.autofill.KeeAutofillService")
    private val gmsProvider = ComponentId("com.google.android.gms", "com.google.android.gms.auth.api.credentials.credman.service.PasswordAndPasskeyService")
    private val gmsAutofill = ComponentId("com.google.android.gms", "com.google.android.gms.autofill.service.AutofillService")
    private val kpAutofill2 = ComponentId("com.kunzisoft.keepass.libre", "com.kunzisoft.keepass.OtherAutofill")

    private val kpProvider2 = ComponentId("com.kunzisoft.keepass.libre", "com.kunzisoft.keepass.OtherProvider")

    private fun entry(component: ComponentId, name: String = component.className, passkey: PasskeySupport = PasskeySupport.UNKNOWN) =
        ProviderEntry(component, name, isSystem = false, passkey = passkey)

    @Test fun unifySkipsProvidersThatDoNotSupportPasskeys() {
        val pwOnly = ComponentId("pw.only", "pw.only.Cred"); val pwOnlyAf = ComponentId("pw.only", "pw.only.Af")
        val result = unifyCandidates(
            providers = listOf(entry(pwOnly, passkey = PasskeySupport.NOT_SUPPORTED),
                entry(kpProvider, passkey = PasskeySupport.SUPPORTED), entry(kpProvider2, passkey = PasskeySupport.NOT_SUPPORTED),
                entry(gmsProvider)),   // UNKNOWN
            autofill = listOf(entry(pwOnlyAf), entry(kpAutofill), entry(gmsAutofill)),
            labelOf = { null },
        )
        assertEquals(setOf(kpProvider.packageName, gmsProvider.packageName), result.map { it.packageName }.toSet())
        assertEquals(listOf(kpProvider), result.first { it.packageName == kpProvider.packageName }.providers.map { it.component })
    }

    @Test
    fun passkeySupportAcceptsBothSpellings() {
        assertEquals(
            PasskeySupport.SUPPORTED,
            passkeySupport(listOf("android.credentials.TYPE_PASSWORD_CREDENTIAL", PASSKEY_TYPE_JETPACK)),
        )
        assertEquals(PasskeySupport.SUPPORTED, passkeySupport(listOf(PASSKEY_TYPE_PLATFORM)))
    }

    @Test
    fun passwordOnlyIsNotSupported() {
        assertEquals(
            PasskeySupport.NOT_SUPPORTED,
            passkeySupport(listOf("android.credentials.TYPE_PASSWORD_CREDENTIAL")),
        )
    }

    @Test
    fun missingOrEmptyCapabilitiesAreUnknown() {
        assertEquals(PasskeySupport.UNKNOWN, passkeySupport(null))
        assertEquals(PasskeySupport.UNKNOWN, passkeySupport(emptyList()))
    }

    @Test
    fun unifyListsOnlyAppsWithBothKinds() {
        val result = unifyCandidates(
            providers = listOf(entry(kpProvider), entry(gmsProvider), entry(OP)),
            autofill = listOf(entry(kpAutofill), entry(gmsAutofill)),
            labelOf = { null },
        )
        assertEquals(
            setOf(kpProvider.packageName, gmsProvider.packageName),
            result.map { it.packageName }.toSet(),
        )
        assertEquals(2, result.size)
    }

    @Test
    fun unifyKeepsEveryServiceOfAnApp() {
        val several = unifyCandidates(
            providers = listOf(entry(kpProvider)),
            autofill = listOf(entry(kpAutofill), entry(kpAutofill2)),
            labelOf = { null },
        ).single()
        assertEquals(2, several.autofill.size)
    }

    @Test
    fun unifyUsesAppLabelOrPackage() {
        val noLabel = unifyCandidates(listOf(entry(kpProvider)), listOf(entry(kpAutofill))) { null }.single()
        assertEquals(kpProvider.packageName, noLabel.appLabel)
        val labelled = unifyCandidates(listOf(entry(kpProvider)), listOf(entry(kpAutofill))) { "KeePassDX" }.single()
        assertEquals("KeePassDX", labelled.appLabel)
    }
}
