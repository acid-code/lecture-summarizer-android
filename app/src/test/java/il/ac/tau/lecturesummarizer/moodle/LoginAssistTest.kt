package il.ac.tau.lecturesummarizer.moodle

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LoginAssistTest {
    private val saved = UniversityLogin("student", "123456789", "old-secret")

    @Test fun autoSubmitNeedsAllThree() {
        assertTrue(saved.canAutoSubmit())
        assertFalse(saved.copy(password = "").canAutoSubmit())
        assertFalse(saved.copy(idNumber = " ").canAutoSubmit())
        assertFalse(UniversityLogin("student", "", "").canAutoSubmit())
    }

    @Test fun prompts() {
        assertEquals(LoginPrompt.None, LoginAssist.prompt(saved, saved.copy(password = "other"), automatic = true))
        assertEquals(LoginPrompt.OfferSave, LoginAssist.prompt(null, saved, automatic = false))
        assertEquals(LoginPrompt.OfferSave, LoginAssist.prompt(saved.copy(password = ""), saved, automatic = false))
        assertEquals(LoginPrompt.ConfirmNewPassword, LoginAssist.prompt(saved, saved.copy(password = "new"), automatic = false))
        assertEquals(LoginPrompt.None, LoginAssist.prompt(saved, saved.copy(idNumber = "111"), automatic = false))
        assertEquals(LoginPrompt.None, LoginAssist.prompt(saved, saved.copy(password = ""), automatic = false))
    }

    @Test fun mergeKeepsOrReplacesPassword() {
        val entered = UniversityLogin("newu", "999", "typed")
        assertEquals(UniversityLogin("newu", "999", "old-secret"), LoginAssist.merge(saved, entered, savePassword = false))
        assertEquals(UniversityLogin("newu", "999", "typed"), LoginAssist.merge(saved, entered, savePassword = true))
        assertEquals(UniversityLogin("a", "b", ""), LoginAssist.merge(null, UniversityLogin("a", "b", "secret"), savePassword = false))
    }

    @Test fun scriptQuotesSecretsAndTargetsTauFields() {
        val nasty = UniversityLogin("user", "123", "p\"ass</script>")
        val js = LoginAssist.script(nasty, autoSubmit = true)
        assertTrue(js.contains("var storedPass=${JSONObject.quote(nasty.password)};"))
        assertFalse(js.contains("var storedPass=${nasty.password}"))
        assertTrue(js.contains("Ecom_User_ID"))
        assertTrue(js.contains("Ecom_User_Pid"))
        assertTrue(js.contains("Ecom_Password"))
        assertTrue(js.contains("loginButton"))
        assertTrue(js.contains("secondFactorDiv"))
        assertTrue(js.contains("errorMessageAlert"))
        assertTrue(js.contains("var auto=true;"))
        assertTrue(LoginAssist.script(saved, autoSubmit = false).contains("var auto=false;"))
    }

    @Test fun loginUrlDetection() {
        assertTrue(LoginAssist.looksLikeLogin("https://nidp.tau.ac.il/nidp/saml2/sso?sid=0"))
        assertTrue(LoginAssist.looksLikeLogin("https://moodle.tau.ac.il/login/index.php"))
        assertFalse(LoginAssist.looksLikeLogin("https://moodle.tau.ac.il/my/"))
        assertFalse(LoginAssist.looksLikeLogin("https://panopto.tau.ac.il/Panopto/Pages/Viewer.aspx"))
    }

    @Test fun safeErrorDropsPasswordEcho() {
        assertEquals("Wrong password", LoginAssist.safeError("  Wrong   password ", "secret"))
        assertNull(LoginAssist.safeError("rejected secret", "secret"))
        assertNull(LoginAssist.safeError("   ", "secret"))
    }

    @Test fun automaticSubmitDoesNotTouchSavedLogin() {
        val session = LoginSession(saved)
        session.onAutoStarted()
        session.onSubmitted(saved.copy(password = "other"), automatic = true)
        assertEquals(saved, session.saved)
        assertFalse(session.askChange)
        assertEquals(LoginFinish.Leave(saved), session.onSuccess())
    }

    @Test fun failedAutoAttemptAsksAndDoesNotSaveARetypeUntilSuccess() {
        val session = LoginSession(saved)
        session.onAutoStarted()
        session.onFailed()
        assertTrue(session.askChange)
        assertEquals(saved, session.saved)
        assertFalse(session.autoSubmit)
        session.confirmPasswordChanged()
        session.onSubmitted(saved.copy(password = "new"), automatic = false)
        session.onFailed()
        assertEquals(saved, session.saved)
        session.onSubmitted(saved.copy(password = "newer"), automatic = false)
        assertEquals(LoginFinish.Leave(saved.copy(password = "newer")), session.onSuccess())
    }

    @Test fun firstSuccessWaitsForSave() {
        val session = LoginSession(UniversityLogin("student", "", ""))
        val entered = UniversityLogin("student", "123456789", "secret")
        session.onSubmitted(entered, automatic = false)
        assertEquals(LoginFinish.Wait, session.onSuccess())
        assertEquals(LoginPrompt.OfferSave, session.prompt)
        assertTrue(session.acceptPrompt())
        assertEquals(entered, session.saved)
    }

    @Test fun decliningSaveKeepsIdentityOnly() {
        val session = LoginSession(UniversityLogin("student", "", ""))
        session.onSubmitted(UniversityLogin("student", "123456789", "secret"), automatic = false)
        assertEquals(LoginFinish.Wait, session.onSuccess())
        assertTrue(session.declinePrompt())
        assertEquals(UniversityLogin("student", "123456789", ""), session.saved)
    }

    @Test fun samePasswordUpdatesIdWithoutAsking() {
        val session = LoginSession(saved)
        session.onSubmitted(saved.copy(idNumber = "111222333"), automatic = false)
        assertNull(session.prompt)
        assertEquals(saved.copy(idNumber = "111222333"), session.saved)
        assertEquals(LoginFinish.Leave(saved.copy(idNumber = "111222333")), session.onSuccess())
    }

    @Test fun changedPasswordAsksOnlyAfterSuccess() {
        val session = LoginSession(saved)
        session.onSubmitted(saved.copy(password = "new"), automatic = false)
        assertEquals(saved, session.saved)
        assertEquals(LoginFinish.Wait, session.onSuccess())
        assertEquals(LoginPrompt.ConfirmNewPassword, session.prompt)
        assertTrue(session.acceptPrompt())
        assertEquals(saved.copy(password = "new"), session.saved)
    }

    @Test fun secondFactorStopsAnotherAutoSubmit() {
        val session = LoginSession(saved)
        session.onAutoStarted()
        session.onSecondFactor()
        assertFalse(session.askChange)
        assertFalse(session.autoSubmit)
    }

    @Test fun noSavedPasswordDoesNotAskIfItChanged() {
        val session = LoginSession(UniversityLogin("student", "123", ""))
        session.onAutoStarted()
        session.onFailed()
        assertFalse(session.askChange)
    }
}
