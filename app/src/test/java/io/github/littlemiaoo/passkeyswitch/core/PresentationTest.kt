package io.github.littlemiaoo.passkeyswitch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PresentationTest {
    @Test fun singleServiceUsesAppLabel() =
        assertEquals("1Password", providerDisplayName("1Password", null, "com.op.Svc", "com.op", false))

    @Test fun multipleServicesAppendServiceLabel() =
        assertEquals("Foo（通行密钥）", providerDisplayName("Foo", "通行密钥", "com.foo.PasskeySvc", "com.foo", true))

    @Test fun multipleServicesWithoutDistinctLabelAppendClassName() =
        assertEquals("Foo（PasskeySvc）", providerDisplayName("Foo", "Foo", "com.foo.PasskeySvc", "com.foo", true))

    @Test fun multipleServicesWithoutAnyLabelAppendClassName() =
        assertEquals("com.foo（PasskeySvc）", providerDisplayName(null, null, "com.foo.PasskeySvc", "com.foo", true))

    @Test fun missingAppLabelFallsBackToPackage() =
        assertEquals("com.foo", providerDisplayName(null, null, "com.foo.S", "com.foo", false))

    @Test fun duplicateNamesAreMadeDistinct() {
        val sameLabelA = ProviderEntry(ComponentId("com.foo", "com.foo.PasskeySvc"), "Foo（通行密钥）", false)
        val sameLabelB = ProviderEntry(ComponentId("com.foo", "com.foo.OtherSvc"), "Foo（通行密钥）", false)
        val twinA = ProviderEntry(ComponentId("com.a", "com.a.Svc"), "密码管理", true)
        val twinB = ProviderEntry(ComponentId("com.b", "com.b.Svc"), "密码管理", true)
        val unique = ProviderEntry(OP, "1Password", false)
        val names = distinctDisplayNames(listOf(sameLabelA, sameLabelB, twinA, twinB, unique)).map { it.displayName }
        assertEquals(names.size, names.toSet().size)
        assertEquals("1Password", names.last())
        assertEquals("Foo（通行密钥·PasskeySvc）", names[0])
        assertEquals("密码管理（com.a）", names[2])
    }
}
