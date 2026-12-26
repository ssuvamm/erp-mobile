package `in`.lumevo.erp

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private const val TEN_MINUTES = 600_000L

/** The browser came back from the site's consent page. */
fun App.finishBrowserSignIn(callback: Uri) {
    val pending = account.read("pending") ?: return
    account.prefs.edit().remove("pending").apply()
    if (System.currentTimeMillis() - pending.optLong("time") > TEN_MINUTES) return say(tr("The sign-in took too long. Please try again."))
    val previous = account.identity
    run(scope) {
        entered(call("oauth_finish", obj("site" to pending.str("site"), "pending" to pending.opt("pending"), "callback" to callback.toString())) as JSONObject, previous)
    }
}

@Composable
fun SignInScreen(app: App) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf("site") }
    var address by remember { mutableStateOf(app.account.site.ifBlank { app.account.lastSite }.removePrefix("https://")) }
    var client by remember { mutableStateOf("") }
    var askClient by remember { mutableStateOf(false) }
    var site by remember { mutableStateOf("") }
    var user by remember { mutableStateOf(app.account.user) }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var challenge by remember { mutableStateOf(JSONObject()) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun useSetup(uri: Uri) {
        address = uri.getQueryParameter("site").orEmpty().removePrefix("https://")
        client = uri.getQueryParameter("client_id").orEmpty()
        askClient = client.isNotBlank()
        step = "site"
    }
    val setup = app.setup.value
    LaunchedEffect(setup) { if (setup != null) { useSetup(setup); app.setup.value = null } }

    fun attempt(block: suspend () -> Unit) {
        error = ""
        busy = true
        app.launch(scope, { busy = false }, { error = it.message.orEmpty() }, block)
    }
    suspend fun checked(): String { site = app.rust("normalize", obj("value" to address.trim())).str("site"); return site }

    /** Sites with a known client ID use the browser. Everyone else has a password. */
    fun next() = attempt {
        val at = checked()
        val id = client.trim().ifBlank { app.account.client(at) }
        if (id.isBlank()) { step = "password"; return@attempt }
        val start = app.call("oauth_start", obj("site" to at, "client_id" to id)) as JSONObject
        app.account.seal("pending", obj("site" to at, "pending" to start.get("pending"), "time" to System.currentTimeMillis()))
        app.external(start.str("url"))
    }
    fun signIn() = attempt {
        if (user.isBlank() || password.isEmpty()) throw ErpError("validation", tr("Enter your email and password."))
        val previous = app.account.identity
        val result = app.call("password", obj("site" to site, "usr" to user.trim(), "pwd" to password)) as JSONObject
        password = ""
        if (result.flag("otp")) { challenge = result; step = "code" } else app.entered(result, previous)
    }
    fun verify() = attempt {
        val previous = app.account.identity
        app.entered(app.call("otp", obj("site" to site, "tmp_id" to challenge.str("tmp_id"), "otp" to code.trim())) as JSONObject, previous)
    }

    Column(Modifier.fillMaxSize().background(erp.deep)) {
      Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 26.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.mark), null, Modifier.size(84.dp))
        Txt("ERP Mobile", Type.heading, androidx.compose.ui.graphics.Color.White, Modifier.padding(top = 4.dp))
      }
      Column(
        Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(erp.canvas).navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Spacer(Modifier.height(22.dp))
        Txt(when (step) { "site" -> tr("Connect to your site"); "password" -> tr("Welcome back"); else -> tr("Check it is you") },
            Type.display, modifier = Modifier.padding(top = 10.dp), align = TextAlign.Center)
        Txt(when (step) {
            "site" -> tr("Enter the address you use to open ERPNext in a browser.")
            "password" -> site.removePrefix("https://")
            else -> plain(challenge.str("message")).ifBlank { tr("Enter the code from your authenticator app or message.") }
        }, Type.body, erp.soft, Modifier.padding(top = 6.dp, bottom = 26.dp), align = TextAlign.Center)

        Column(Modifier.widthIn(max = 460.dp), Arrangement.spacedBy(12.dp)) {
            when (step) {
                "site" -> {
                    Field(tr("Site address"), address, hint = "erp.yourcompany.com", keyboard = KeyboardType.Uri, error = error, ime = ImeAction.Go,
                        onIme = ::next, modifier = Modifier.testTag("site"),
                        trailing = { IconBtn("qr-code", tr("Scan a setup code"), erp.accent) { app.media.scan { raw -> app.scanSetup(raw, ::useSetup) } } }) { address = it; error = "" }
                    if (askClient) Field(tr("Client ID"), client, hint = tr("From your administrator")) { client = it }
                    Btn(tr("Continue"), Modifier.fillMaxWidth(), busy = busy, enabled = address.isNotBlank(), onClick = ::next)
                    if (askClient) Btn(tr("Use a password instead"), Modifier.fillMaxWidth(), Look.Quiet, enabled = address.isNotBlank() && !busy) { attempt { checked(); step = "password" } }
                    else Btn(tr("Sign in through the browser instead"), Modifier.fillMaxWidth(), Look.Quiet) { client = app.account.client("https://" + address.trim()); askClient = true }
                }
                "password" -> {
                    Field(tr("Email or username"), user, keyboard = KeyboardType.Email, ime = ImeAction.Next) { user = it; error = "" }
                    Field(tr("Password"), password, keyboard = KeyboardType.Password, secret = true, error = error, ime = ImeAction.Go, onIme = ::signIn) { password = it; error = "" }
                    Btn(tr("Sign in"), Modifier.fillMaxWidth(), busy = busy, onClick = ::signIn)
                    Btn(tr("Use another site"), Modifier.fillMaxWidth(), Look.Quiet) { step = "site"; error = "" }
                }
                else -> {
                    Field(tr("Code"), code, keyboard = KeyboardType.NumberPassword, error = error, ime = ImeAction.Go, onIme = ::verify) { code = it; error = "" }
                    Btn(tr("Verify"), Modifier.fillMaxWidth(), busy = busy, enabled = code.isNotBlank(), onClick = ::verify)
                    Btn(tr("Start again"), Modifier.fillMaxWidth(), Look.Quiet) { step = "site"; error = "" }
                }
            }
        }
        Spacer(Modifier.weight(1f).heightIn(min = 32.dp))
        if (step == "site") Btn(tr("Look around with sample data"), look = Look.Quiet, icon = "sparkles") { app.openSample() }
        Txt(tr("Your sign-in goes straight to your site. Nothing is sent to anyone else."), Type.small, erp.faint,
            Modifier.padding(top = 4.dp, bottom = 16.dp), align = TextAlign.Center)
      }
    }
}

private fun App.scanSetup(raw: String, use: (Uri) -> Unit) {
    val uri = Uri.parse(raw.trim())
    when {
        uri.scheme == "in.lumevo.erp" && uri.host == "setup" -> use(uri)
        uri.scheme == "https" -> use(Uri.parse("in.lumevo.erp://setup?site=" + enc(raw.trim())))
        else -> say(tr("That is not a setup code. Ask your administrator for one."))
    }
}
