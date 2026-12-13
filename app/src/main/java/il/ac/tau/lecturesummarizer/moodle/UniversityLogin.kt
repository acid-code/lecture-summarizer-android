package il.ac.tau.lecturesummarizer.moodle

import org.json.JSONObject

/** University IdP fields. The password is never written to the plain Moodle prefs. */
data class UniversityLogin(
    val username: String,
    val idNumber: String,
    val password: String,
) {
    fun canAutoSubmit(): Boolean =
        username.isNotBlank() && idNumber.isNotBlank() && password.isNotBlank()
}

enum class LoginPrompt { None, OfferSave, ConfirmNewPassword }

private enum class SaveChoice { Keep, Ask, Replace }

sealed class LoginFinish {
    data object Wait : LoginFinish()
    data class Leave(val saved: UniversityLogin) : LoginFinish()
}

/**
 * What to do with a sign-in attempt.
 * A rejected password is not stored. A new password is stored only after the session actually starts,
 * and only if the user agreed (or already said the old one had changed).
 */
class LoginSession(saved: UniversityLogin) {
    var saved: UniversityLogin = saved
        private set
    var askChange: Boolean = false
        private set
    var prompt: LoginPrompt? = null
        private set

    private var candidate: UniversityLogin? = null
    private var candidateSave = SaveChoice.Keep
    private var expectNewPassword = false
    private var autoTried = false
    private var askedChange = false
    var gaveUp: Boolean = false
        private set
    var failed: Boolean = false
        private set
    private var waitingToLeave = false

    val autoSubmit: Boolean get() = saved.canAutoSubmit() && !autoTried && !gaveUp

    fun onAutoStarted() {
        autoTried = true
    }

    fun onSecondFactor() {
        autoTried = true
        askChange = false
        failed = false
    }

    fun onSubmitted(entered: UniversityLogin, automatic: Boolean) {
        if (automatic) return
        failed = false
        val clean = entered.copy(username = entered.username.trim(), idNumber = entered.idNumber.trim())
        candidate = clean
        candidateSave = when {
            clean.password.isEmpty() -> SaveChoice.Keep.also { persistIdentity(clean) }
            expectNewPassword && clean.password != saved.password -> SaveChoice.Replace
            else -> when (LoginAssist.prompt(saved, clean, automatic = false)) {
                LoginPrompt.None -> SaveChoice.Keep.also { persistIdentity(clean) }
                LoginPrompt.OfferSave, LoginPrompt.ConfirmNewPassword -> SaveChoice.Ask
            }
        }
    }

    fun onFailed() {
        candidateSave = SaveChoice.Keep
        prompt = null
        waitingToLeave = false
        gaveUp = true
        failed = true
        if (saved.password.isNotBlank() && autoTried && !askedChange) {
            askedChange = true
            askChange = true
        }
    }

    fun dismissChangeQuestion() {
        askChange = false
    }

    /** User said the saved password is outdated. The next different password is kept if sign-in then succeeds. */
    fun confirmPasswordChanged() {
        askChange = false
        expectNewPassword = true
        gaveUp = true
    }

    fun forgetPassword() {
        saved = saved.copy(password = "")
        gaveUp = true
        failed = false
        expectNewPassword = false
        candidateSave = SaveChoice.Keep
        askChange = false
        prompt = null
    }

    fun onSuccess(): LoginFinish {
        if (candidateSave == SaveChoice.Ask) {
            val entered = candidate
            if (entered != null) {
                val next = LoginAssist.prompt(saved, entered, automatic = false)
                if (next != LoginPrompt.None) {
                    prompt = next
                    waitingToLeave = true
                    return LoginFinish.Wait
                }
            }
        }
        if (candidateSave == SaveChoice.Replace) {
            candidate?.let { saved = LoginAssist.merge(saved, it, savePassword = true) ?: saved }
        }
        prompt = null
        waitingToLeave = false
        candidateSave = SaveChoice.Keep
        return LoginFinish.Leave(saved)
    }

    /** @return true when sign-in already succeeded and the screen should close. */
    fun acceptPrompt(): Boolean {
        candidate?.let { saved = LoginAssist.merge(saved, it, savePassword = true) ?: saved }
        return closePrompt()
    }

    fun declinePrompt(): Boolean {
        candidate?.let { saved = LoginAssist.merge(saved, it, savePassword = false) ?: saved }
        return closePrompt()
    }

    private fun closePrompt(): Boolean {
        prompt = null
        candidateSave = SaveChoice.Keep
        val leave = waitingToLeave
        waitingToLeave = false
        return leave
    }

    private fun persistIdentity(entered: UniversityLogin) {
        saved = LoginAssist.merge(saved, entered, savePassword = false) ?: saved
    }
}

object LoginAssist {
    fun prompt(stored: UniversityLogin?, entered: UniversityLogin, automatic: Boolean): LoginPrompt {
        if (automatic || entered.password.isEmpty()) return LoginPrompt.None
        if (stored == null || stored.password.isEmpty()) return LoginPrompt.OfferSave
        if (stored.password != entered.password) return LoginPrompt.ConfirmNewPassword
        return LoginPrompt.None
    }

    /** Keep the previous password unless [savePassword] and [entered] actually has one. */
    fun merge(stored: UniversityLogin?, entered: UniversityLogin, savePassword: Boolean): UniversityLogin? {
        val username = entered.username.trim().ifBlank { stored?.username.orEmpty() }
        val idNumber = entered.idNumber.trim().ifBlank { stored?.idNumber.orEmpty() }
        val password = if (savePassword && entered.password.isNotEmpty()) entered.password else stored?.password.orEmpty()
        if (username.isBlank() && idNumber.isBlank() && password.isEmpty()) return null
        return UniversityLogin(username, idNumber, password)
    }

    fun looksLikeLogin(url: String): Boolean {
        val u = url.lowercase()
        if ("panopto" in u) return false
        return "login" in u || "nidp" in u || "saml" in u || "/idp" in u || "signin" in u
    }

    /** Page error text safe to show above the form. Drops anything that echoes the password. */
    fun safeError(message: String, password: String): String? {
        val clean = message.trim().replace(Regex("\\s+"), " ").take(180)
        if (clean.isBlank()) return null
        if (password.isNotEmpty() && clean.contains(password)) return null
        return clean
    }

    /**
     * Fill the TAU IdP (or a generic username/password form) and click once.
     * Values are JSON-quoted so they cannot break out of the script.
     */
    fun script(login: UniversityLogin, autoSubmit: Boolean): String = buildString {
        append("(function(){try{")
        append("var storedUser=").append(JSONObject.quote(login.username)).append(';')
        append("var storedId=").append(JSONObject.quote(login.idNumber)).append(';')
        append("var storedPass=").append(JSONObject.quote(login.password)).append(';')
        append("var auto=").append(if (autoSubmit) "true" else "false").append(';')
        append(SCRIPT_BODY)
        append("}catch(e){}})();")
    }

    const val CLEAR_PASSWORD_JS =
        "(function(){window.__lsStop=1;var p=document.getElementById('Ecom_Password')||document.querySelector('input[type=password]');if(!p)return;p.__lsTouched=1;p.value='';try{p.focus();}catch(e){}})();"

    private const val SCRIPT_BODY = """
function byId(id){return document.getElementById(id);}
var userEl,idEl,passEl,btn;
if(byId('Ecom_User_ID')||byId('Ecom_User_Pid')||byId('Ecom_Password')){
  userEl=byId('Ecom_User_ID'); idEl=byId('Ecom_User_Pid'); passEl=byId('Ecom_Password'); btn=byId('loginButton');
}else{
  userEl=document.querySelector('input[name=username],input[name=user],input[name=j_username],input[name=Email],input[autocomplete=username],input[autocomplete=email]')
    ||document.querySelector('form input[type=text],form input[type=email]');
  passEl=document.querySelector('input[type=password],input[name=password],input[name=j_password],input[autocomplete=current-password]');
  btn=document.querySelector('#loginButton,button[type=submit],input[type=submit]');
}
function mark(el,ac,name){
  if(!el)return;
  el.setAttribute('autocomplete',ac);
  if(!el.getAttribute('name'))el.setAttribute('name',name);
  el.setAttribute('autocapitalize','off');
  el.setAttribute('autocorrect','off');
  el.setAttribute('spellcheck','false');
}
mark(userEl,'username','username');
mark(idEl,'off','idNumber');
mark(passEl,'current-password','password');
function fill(el,value){
  if(!el||!value||el.__lsTouched||el.value)return;
  el.__lsFilling=1;
  el.value=value;
  try{el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}catch(err){}
  el.__lsFilling=0;
}
function arm(el){
  if(!el||el.__lsArm)return;
  el.__lsArm=1;
  el.addEventListener('input',function(){if(!el.__lsFilling)el.__lsTouched=1;});
}
arm(userEl);arm(idEl);arm(passEl);
function val(el){return (el&&el.value)||'';}
function report(automatic){
  try{LsAndroid.submitted(val(userEl),val(idEl),val(passEl),automatic?'1':'0');}catch(err){}
}
if(btn&&!btn.__ls){
  btn.__ls=1;
  btn.addEventListener('click',function(){
    window.__lsClickSeen=1;
    var automatic=window.__lsAutoClick===true;
    window.__lsAutoClick=false;
    window.__lsFailReported=0;
    report(automatic);
    setTimeout(function(){window.__lsClickSeen=0;},0);
  },true);
}
var form=userEl&&userEl.form;
if(form&&!form.__ls){
  form.__ls=1;
  form.addEventListener('submit',function(){if(!window.__lsClickSeen)report(window.__lsAutoClick===true);},true);
}
function shown(el){
  if(!el||!window.getComputedStyle)return false;
  var cs=window.getComputedStyle(el);
  return !!cs&&cs.display!=='none'&&cs.visibility!=='hidden';
}
function errors(){
  var out=[];
  var alert=byId('errorMessageAlert');
  var msg=byId('errMsg');
  if(alert&&shown(alert)&&msg&&(msg.textContent||'').trim())out.push(msg.textContent.trim());
  ['usernameError','idnumError','passwordError'].forEach(function(id){
    var el=byId(id);
    var t=el?(el.textContent||'').trim():'';
    if(el&&shown(el)&&t)out.push(t);
  });
  return out;
}
function scan(){
  var second=byId('secondFactorDiv');
  if(second&&shown(second)){
    if(!window.__ls2fa){window.__ls2fa=1;try{LsAndroid.secondFactor();}catch(err){}}
    return;
  }
  if(window.__lsFailReported)return;
  var found=errors();
  if(!found.length)return;
  window.__lsFailReported=1;
  try{LsAndroid.failed(found[0]);}catch(err){}
}
window.__lsTry=function(){
  if(window.__lsStop)return;
  fill(userEl,storedUser); fill(idEl,storedId); fill(passEl,storedPass);
  scan();
  if(window.__ls2fa||window.__lsStop)return;
  var box=byId('loginOptions');
  var ready=!box||shown(box);
  function same(el,stored){return !stored||(!!el&&el.value===stored);}
  var idOk=!idEl||(val(idEl)&&same(idEl,storedId));
  if(auto&&ready&&!window.__lsDidAuto&&btn&&val(userEl)&&val(passEl)&&same(userEl,storedUser)&&same(passEl,storedPass)&&idOk&&!errors().length){
    window.__lsDidAuto=1;
    window.__lsAutoClick=1;
    setTimeout(function(){
      if(window.__lsStop||window.__ls2fa||!same(userEl,storedUser)||!same(passEl,storedPass)||(idEl&&storedId&&!same(idEl,storedId))){
        window.__lsAutoClick=false; return;
      }
      try{LsAndroid.started();}catch(err){}
      try{btn.click();}catch(err){}
    },200);
  }else if(passEl&&!val(passEl)&&!passEl.__lsFocused){
    passEl.__lsFocused=1;
    try{passEl.focus();}catch(err){}
  }
};
if(!window.__lsWatch){
  window.__lsWatch=1;
  try{
    var obs=new MutationObserver(function(){if(window.__lsTry)window.__lsTry();});
    obs.observe(document.documentElement,{subtree:true,attributes:true,childList:true,characterData:true});
  }catch(err){}
}
window.__lsTry();
"""
}
