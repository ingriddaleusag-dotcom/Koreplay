package com.github.tvbox.osc.mobile.data.pan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanAccountCenterTest {

    @Test fun cookieFieldExtracts() {
        assertEquals("abc", PanCredentialLogic.cookieField("__pus=abc; x=1", "__pus"))
        assertEquals("1", PanCredentialLogic.cookieField(" __pus = abc ; x=1 ", "x"))
        assertNull(PanCredentialLogic.cookieField("x=1", "__pus"))
        assertNull(PanCredentialLogic.cookieField("__pus=; x=1", "__pus"))
        assertNull(PanCredentialLogic.cookieField("", "__pus"))
    }

    @Test fun renewalOnlySameAccount() {
        assertTrue(
            PanCredentialLogic.renewalAccepted(
                PanDrive.QUARK, "__pus=abc; a=1", "__pus=abc; a=2",
            ),
        )
        assertFalse(
            PanCredentialLogic.renewalAccepted(
                PanDrive.QUARK, "__pus=abc; a=1", "__pus=xyz; a=2",
            ),
        )
        assertFalse(
            PanCredentialLogic.renewalAccepted(
                PanDrive.BAIDU, "BDUSS=one", "BDUSS=two",
            ),
        )
        assertTrue(
            PanCredentialLogic.renewalAccepted(
                PanDrive.PAN115, "UID=42; CID=a", "UID=42; CID=b",
            ),
        )
    }

    @Test fun renewalRejectsNonRenewableAndMissing() {
        assertFalse(
            PanCredentialLogic.renewalAccepted(PanDrive.ALI, "token1", "token2"),
        )
        assertFalse(
            PanCredentialLogic.renewalAccepted(PanDrive.QUARK_TV, "{}", "{}"),
        )
        assertFalse(
            PanCredentialLogic.renewalAccepted(PanDrive.QUARK, null, "__pus=abc"),
        )
        assertFalse(
            PanCredentialLogic.renewalAccepted(PanDrive.QUARK, "__pus=abc", ""),
        )
        assertFalse(
            PanCredentialLogic.renewalAccepted(PanDrive.QUARK, "a=1", "__pus=abc"),
        )
    }

    @Test fun looksValidChecksIdentityField() {
        assertTrue(PanCredentialLogic.looksValid(PanDrive.QUARK, "__pus=abc"))
        assertFalse(PanCredentialLogic.looksValid(PanDrive.QUARK, "a=1"))
        assertFalse(PanCredentialLogic.looksValid(PanDrive.QUARK, ""))
        assertTrue(PanCredentialLogic.looksValid(PanDrive.ALI, "refresh-token"))
        assertFalse(PanCredentialLogic.looksValid(PanDrive.ALI, "  "))
    }

    @Test fun envKeysMatchDrpyNode() {
        assertEquals("quark_cookie", PanDrive.QUARK.envKey)
        assertEquals("uc_cookie", PanDrive.UC.envKey)
        assertEquals("ali_token", PanDrive.ALI.envKey)
        assertEquals("baidu_cookie", PanDrive.BAIDU.envKey)
        assertEquals("pan115_cookie", PanDrive.PAN115.envKey)
        assertEquals(PanDrive.QUARK, PanDrive.byEnvKey("quark_cookie"))
        assertNull(PanDrive.byEnvKey("unknown_key"))
    }
}
