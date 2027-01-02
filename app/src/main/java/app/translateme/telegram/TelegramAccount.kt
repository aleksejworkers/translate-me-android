package app.translateme.telegram

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

data class Contact(val id: Long, val name: String)

enum class LoginStep { KEY, WAIT, PHONE, CODE, PASSWORD, UNSUPPORTED, READY }

/** [hint] belongs to the step: the password hint or the name of an unsupported step. [error] is Telegram's code. */
data class AccountState(
    val step: LoginStep = LoginStep.WAIT,
    val hint: String = "",
    val codeInApp: Boolean = false,
    val canResend: Boolean = false,
    val busy: Boolean = false,
    val error: String = "",
    val contacts: List<Contact> = emptyList(),
)

data class ApiKey(val id: Int, val hash: String) {
    /** Must not get into the log by accident. */
    override fun toString() = "ApiKey"
}

/** The key a user got at my.telegram.org for themselves; it stays on the phone. */
interface KeyStore {
    var key: ApiKey?
}

/** Signs in and lists contacts. Runs in a single-threaded [scope]. */
class TelegramAccount(
    private val scope: CoroutineScope,
    private val td: TdClient,
    private val keys: KeyStore,
    private val directory: String,
    private val device: String,
    private val version: String,
    /** The key of this app; null in builds made without it. */
    private val builtIn: ApiKey?,
    private val onCallUpdate: (JSONObject) -> Unit,
    private val log: (String, Throwable?) -> Unit,
) {
    private val mutable = MutableStateFlow(AccountState())
    val state: StateFlow<AccountState> = mutable

    val hasBuiltInKey get() = builtIn != null

    private val mutableOwnKey = MutableStateFlow(keys.key != null)
    /** Whether the user entered a key of their own. */
    val ownKey: StateFlow<Boolean> = mutableOwnKey

    /** The user wants to enter a key although there is one. */
    @Volatile private var askKey = false

    fun start() = td.start { update ->
        when (update.type) {
            "updateAuthorizationState" -> authorization(update.getJSONObject("authorization_state"))
            "updateCall", "updateNewCallSignalingData" -> onCallUpdate(update)
        }
    }

    /** Also works later, from the menu. Returns false if this cannot be a key. */
    fun setKey(id: String, hash: String): Boolean {
        val number = id.trim().toIntOrNull()
        if (number == null || !hash.trim().matches(Regex("[0-9a-fA-F]{32}"))) {
            mutable.update { it.copy(error = BAD_KEY) }
            return false
        }
        use(ApiKey(number, hash.trim()))
        return true
    }

    fun useBuiltInKey() = use(null)

    private fun use(own: ApiKey?) {
        keys.key = own
        mutableOwnKey.value = own != null
        askKey = false
        // TDLib takes a key only at its start.
        if (mutable.value.step == LoginStep.KEY) initialize() else submit(td("close"))
    }

    /** Back to the first step, for example after a typo in the key. */
    fun changeKey() {
        askKey = true
        keys.key = null
        mutableOwnKey.value = false
        submit(td("close"))
    }

    /** People write +49…, 0049… or 49…; Telegram wants the first one. */
    fun setPhone(phone: String) = submit(td("setAuthenticationPhoneNumber", "phone_number" to "+" + phone.filter { it.isDigit() }.removePrefix("00")))
    /** Telegram accepts another number while it waits for the code or the password. */
    fun changePhone() = step(LoginStep.PHONE)
    fun resendCode() = submit(td("resendAuthenticationCode"))
    fun setCode(code: String) = submit(td("checkAuthenticationCode", "code" to code.filter { it.isDigit() }))
    fun setPassword(password: String) = submit(td("checkAuthenticationPassword", "password" to password))
    fun logOut() = submit(td("logOut"))

    private fun authorization(auth: JSONObject) {
        log(auth.type, null)
        when (auth.type) {
            "authorizationStateWaitTdlibParameters" -> if (askKey || (keys.key ?: builtIn) == null) step(LoginStep.KEY) else initialize()
            "authorizationStateWaitPhoneNumber" -> step(LoginStep.PHONE)
            "authorizationStateWaitCode" -> {
                val info = auth.getJSONObject("code_info")
                val type = info.getJSONObject("type").type
                step(LoginStep.CODE)
                mutable.update { it.copy(codeInApp = type == "authenticationCodeTypeTelegramMessage", canResend = !info.isNull("next_type")) }
            }
            "authorizationStateWaitPassword" -> step(LoginStep.PASSWORD, auth.optString("password_hint"))
            "authorizationStateReady" -> {
                step(LoginStep.READY)
                loadContacts()
            }
            "authorizationStateLoggingOut", "authorizationStateClosing" -> step(LoginStep.WAIT)
            "authorizationStateClosed" -> td.restart()
            else -> step(LoginStep.UNSUPPORTED, auth.type.removePrefix("authorizationState"))
        }
    }

    private fun step(step: LoginStep, hint: String = "") {
        mutable.value = AccountState(step, hint)
    }

    /** No chats, messages or files are kept: the app needs only contacts and calls. */
    private fun initialize() {
        val key = keys.key ?: builtIn ?: return
        submit(
            td(
                "setTdlibParameters", "use_test_dc" to false, "database_directory" to directory, "files_directory" to directory,
                "use_file_database" to false, "use_chat_info_database" to false, "use_message_database" to false, "use_secret_chats" to false,
                "api_id" to key.id, "api_hash" to key.hash, "system_language_code" to Locale.getDefault().language, "device_model" to device, "application_version" to version,
            ),
        )
    }

    fun loadContacts() {
        scope.launch {
            try {
                val ids = td.request(td("getContacts")).getJSONArray("user_ids")
                val people = (0 until ids.length()).mapNotNull { contact(td.request(td("getUser", "user_id" to ids.getLong(it)))) }
                log("${people.size} contacts", null)
                mutable.update { it.copy(contacts = people.sortedBy { person -> person.name.lowercase() }) }
            } catch (e: TdException) {
                log("no contacts", e)
                mutable.update { it.copy(error = e.message.orEmpty()) }
            }
        }
    }

    private fun contact(user: JSONObject): Contact? {
        if (user.getJSONObject("type").type != "userTypeRegular") return null
        val name = "${user.optString("first_name")} ${user.optString("last_name")}".trim()
        return Contact(user.getLong("id"), name.ifEmpty { "…" })
    }

    private fun submit(request: JSONObject) {
        mutable.update { it.copy(busy = true, error = "") }
        scope.launch {
            try {
                td.request(request)
            } catch (e: TdException) {
                // The type only: the request itself holds the phone number, code or password.
                log("${request.type} failed: ${e.code} ${e.message}", null)
                mutable.update { it.copy(error = e.message.orEmpty()) }
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }

    companion object {
        const val BAD_KEY = "BAD_KEY"
    }
}
