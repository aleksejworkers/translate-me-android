package app.translateme.telegram

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.drinkless.tdlib.JsonClient
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/** [message] is Telegram's own code such as PHONE_CODE_INVALID. */
class TdException(val code: Int, message: String) : Exception(message)

/** The JSON interface of TDLib, replaced in tests. */
interface TdNative {
    fun create(): Int
    fun send(client: Int, request: String)

    /** Blocks for up to a second. */
    fun receive(): String?
}

object TdLibrary : TdNative {
    init {
        // The library log would contain phone numbers and names.
        JsonClient.execute("""{"@type":"setLogVerbosityLevel","new_verbosity_level":0}""")
    }

    override fun create() = JsonClient.createClientId()
    override fun send(client: Int, request: String) = JsonClient.send(client, request)
    override fun receive(): String? = JsonClient.receive(1.0)
}

fun td(type: String, vararg fields: Pair<String, Any?>): JSONObject =
    JSONObject().put("@type", type).apply { fields.forEach { (name, value) -> put(name, value) } }

val JSONObject.type: String get() = getString("@type")

/** Pairs answers with requests. Updates are delivered to [onUpdate] one by one, in order. */
class TdClient(
    private val native: TdNative,
    private val scope: CoroutineScope,
    private val receiver: CoroutineContext,
    private val log: (String, Throwable?) -> Unit,
) {
    private val waiting = ConcurrentHashMap<Long, CompletableDeferred<JSONObject>>()
    private val nextId = AtomicLong()
    @Volatile private var client = 0

    fun start(onUpdate: suspend (JSONObject) -> Unit) {
        client = native.create()
        // TDLib stays silent until it gets the first request.
        native.send(client, td("getOption", "name" to "version").toString())
        scope.launch {
            while (true) {
                val answer = JSONObject(runInterruptible(receiver) { native.receive() } ?: continue)
                if (answer.optInt("@client_id") != client) continue
                if (answer.has("@extra")) {
                    waiting.remove(answer.getLong("@extra"))?.complete(answer)
                } else if (answer.type.startsWith("update")) {
                    try {
                        onUpdate(answer)
                    } catch (e: JSONException) {
                        // One unexpected update must not stop all others.
                        log("${answer.type} not understood", e)
                    }
                }
            }
        }
    }

    /** TDLib needs a new client after the previous one was closed. */
    fun restart() {
        waiting.values.forEach { it.cancel() }
        waiting.clear()
        client = native.create()
        native.send(client, td("getOption", "name" to "version").toString())
    }

    suspend fun request(request: JSONObject): JSONObject {
        val id = nextId.incrementAndGet()
        val answer = CompletableDeferred<JSONObject>()
        waiting[id] = answer
        try {
            native.send(client, request.put("@extra", id).toString())
            val result = answer.await()
            if (result.type == "error") throw TdException(result.getInt("code"), result.getString("message"))
            return result
        } finally {
            waiting.remove(id)
        }
    }
}
