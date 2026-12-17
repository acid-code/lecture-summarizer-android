package il.ac.tau.lecturesummarizer.moodle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilentSignInTest {
    @Test fun moodleLandingIgnoresTheIdp() {
        val base = "https://moodle.tau.ac.il"
        assertFalse(SilentSignIn.moodleLanded(base, "https://nidp.tau.ac.il/nidp/saml2/sso"))
        assertFalse(SilentSignIn.moodleLanded(base, "https://moodle.tau.ac.il/login/index.php"))
        assertFalse(SilentSignIn.moodleLanded(base, "https://moodle.tau.ac.il/auth/saml2/login.php"))
        assertTrue(SilentSignIn.moodleLanded(base, "https://moodle.tau.ac.il/my/"))
    }

    @Test fun aRejectedPasswordWaitsLongerThanATimeout() {
        val now = 1_000_000L
        assertEquals(now + SilentSignIn.HARD_COOLDOWN_MS, SilentSignIn.blockUntil(now, hard = true))
        assertEquals(now + SilentSignIn.SOFT_COOLDOWN_MS, SilentSignIn.blockUntil(now, hard = false))
        assertTrue(SilentSignIn.HARD_COOLDOWN_MS > SilentSignIn.SOFT_COOLDOWN_MS)
    }
}
