package app.translateme

import app.translateme.engine.Pcm
import app.translateme.telegram.AccountState
import app.translateme.telegram.ApiKey
import app.translateme.telegram.CallEnd
import app.translateme.telegram.CallMedia
import app.translateme.telegram.CallPhase
import app.translateme.telegram.Chunks
import app.translateme.telegram.BuiltInKey
import app.translateme.telegram.KeyStore
import app.translateme.telegram.LoginStep
import app.translateme.telegram.NtgMedia
import app.translateme.telegram.OutgoingSound
import app.translateme.telegram.TdClient
import app.translateme.telegram.TdNative
import app.translateme.telegram.TelegramAccount
import app.translateme.telegram.TelegramCall
import app.translateme.telegram.td
import app.translateme.telegram.type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class TelegramTest {
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    private val logged = StringBuilder()
    private val log = { message: String, error: Throwable? -> synchronized(logged) { logged.append(message).append(error ?: "").append('\n') }; Unit }

    /** Telegram's side: records requests and answers with [answer] or "ok". */
    private inner class FakeTd : TdNative {
        val requests = LinkedBlockingQueue<JSONObject>()
        val incoming = LinkedBlockingQueue<String>()
        var clients = 0
        var answer: (JSONObject) -> JSONObject? = { null }

        override fun create() = ++clients
        override fun receive(): String? = incoming.poll(50, TimeUnit.MILLISECONDS)
        override fun send(client: Int, request: String) {
            val json = JSONObject(request)
            if (json.type == "getOption") return
            requests += json
            incoming += (answer(json) ?: td("ok")).put("@extra", json.get("@extra")).put("@client_id", client).toString()
        }

        fun update(type: String, vararg fields: Pair<String, Any?>) {
            incoming += td(type, *fields).put("@client_id", clients).toString()
        }

        fun authorization(state: JSONObject) = update("updateAuthorizationState", "authorization_state" to state)
        fun next(type: String): JSONObject = generateSequence { requests.poll(5, TimeUnit.SECONDS) }.first { it.type == type }
    }

    private class FakeMedia : CallMedia {
        val events = LinkedBlockingQueue<String>()
        var connected: (Boolean) -> Unit = {}
        var emit: (ByteArray) -> Unit = {}
        override val incoming: Flow<FloatArray> = emptyFlow()
        override fun connect(ready: JSONObject, onSignal: (ByteArray) -> Unit, onConnected: (Boolean) -> Unit) {
            emit = onSignal
            connected = onConnected
            events += "connect"
        }
        override fun signal(data: ByteArray) { events += "signal ${String(data)}" }
        override suspend fun say(pcm: Pcm) = Unit
        override fun close() { events += "close" }
    }

    private val fake = FakeTd()
    private val client = TdClient(fake, scope, Dispatchers.IO, log)

    @After fun stop() = scope.cancel()

    private fun await(what: String, condition: () -> Boolean) {
        repeat(500) { if (condition()) return; Thread.sleep(10) }
        throw AssertionError("$what did not happen\n$logged")
    }

    private fun call(state: JSONObject) = fake.update("updateCall", "call" to JSONObject().put("id", 7).put("user_id", 42).put("is_outgoing", true).put("state", state))

    private fun startCall(media: FakeMedia, answer: JSONObject = td("callId", "id" to 7)): TelegramCall {
        lateinit var call: TelegramCall
        fake.answer = { if (it.type == "createCall") answer else null }
        client.start { call.onUpdate(it) }
        call = TelegramCall(scope, client, 42, "Secret Name", td("callProtocol"), media, { String(it) }, String::toByteArray, log)
        return call
    }

    private val ready = td("callStateReady", "emojis" to JSONArray(listOf("🐶", "🍏")))

    @Test fun `a call goes from dialing to talking and is hung up`() {
        val media = FakeMedia()
        val call = startCall(media)
        assertEquals(42L, fake.next("createCall").getLong("user_id"))
        call(td("callStatePending", "is_created" to true, "is_received" to true))
        await("ringing") { call.state.value.phase == CallPhase.RINGING }

        fake.update("updateNewCallSignalingData", "call_id" to 7, "data" to "early")
        fake.update("updateNewCallSignalingData", "call_id" to 8, "data" to "foreign")
        call(ready)
        assertEquals(listOf("connect", "signal early"), List(2) { media.events.poll(5, TimeUnit.SECONDS) })
        repeat(3) { media.emit("p$it".toByteArray()) }
        assertEquals(listOf("p0", "p1", "p2"), List(3) { fake.next("sendCallSignalingData").getString("data") })
        media.connected(true)
        await("talking") { call.state.value.phase == CallPhase.TALKING }
        assertEquals("🐶 🍏", call.state.value.emojis)

        call.hangUp()
        assertEquals(7, fake.next("discardCall").getInt("call_id"))
        assertEquals(CallEnd.FINISHED, call.state.value.end)
        assertEquals("close", media.events.poll(5, TimeUnit.SECONDS))
        assertFalse(logged.contains("Secret"))
    }

    @Test fun `a declined call is not a lost one`() {
        val declined = startCall(FakeMedia())
        call(td("callStateDiscarded", "reason" to td("callDiscardReasonDeclined")))
        await("declined") { declined.state.value.end == CallEnd.DECLINED }
    }

    @Test fun `privacy settings are reported`() {
        val call = startCall(FakeMedia(), td("error", "code" to 400, "message" to "USER_PRIVACY_RESTRICTED"))
        await("refused") { call.state.value.end == CallEnd.FAILED }
        assertEquals("USER_PRIVACY_RESTRICTED", call.state.value.reason)
    }

    @Test fun `lost connection ends the call`() {
        val media = FakeMedia()
        val call = startCall(media)
        call(ready)
        media.events.poll(5, TimeUnit.SECONDS)
        media.connected(false)
        await("lost") { call.state.value.end == CallEnd.LOST }
        assertTrue(fake.next("discardCall").getBoolean("is_disconnected"))
    }

    @Test fun `signing in asks for key, phone, code and password`() {
        val keys = object : KeyStore { override var key: ApiKey? = null }
        val account = TelegramAccount(scope, client, keys, "/dir", "phone", "1", null, {}, log)
        fun at(step: LoginStep): AccountState { await("$step") { account.state.value.step == step }; return account.state.value }
        account.start()
        fake.authorization(td("authorizationStateWaitTdlibParameters"))
        at(LoginStep.KEY)
        account.setKey("12a", "short")
        assertEquals(TelegramAccount.BAD_KEY, account.state.value.error)
        account.setKey(" 123 ", "0123456789abcdef0123456789abcdef")
        val parameters = fake.next("setTdlibParameters")
        assertEquals(123, parameters.getInt("api_id"))
        assertFalse(parameters.getBoolean("use_message_database"))

        fake.authorization(td("authorizationStateWaitPhoneNumber"))
        at(LoginStep.PHONE)
        fake.answer = { if (it.type == "setAuthenticationPhoneNumber") td("error", "code" to 400, "message" to "PHONE_NUMBER_INVALID") else null }
        account.setPhone("+49 (151) 555-01")
        assertEquals("+4915155501", fake.next("setAuthenticationPhoneNumber").getString("phone_number"))
        await("error") { account.state.value.error == "PHONE_NUMBER_INVALID" && !account.state.value.busy }

        fake.authorization(td("authorizationStateWaitCode", "code_info" to JSONObject().put("type", td("authenticationCodeTypeTelegramMessage", "length" to 5))))
        assertEquals("", at(LoginStep.CODE).error)
        await("app") { account.state.value.codeInApp }
        fake.authorization(td("authorizationStateWaitPassword", "password_hint" to "cat"))
        assertEquals("cat", at(LoginStep.PASSWORD).hint)

        fake.answer = {
            when (it.type) {
                "getContacts" -> td("users", "user_ids" to JSONArray(listOf(2L, 1L, 3L)))
                "getUser" -> it.getLong("user_id").let { id ->
                    td("user", "id" to id, "first_name" to "P$id", "last_name" to "", "type" to td(if (id == 3L) "userTypeBot" else "userTypeRegular"))
                }
                else -> null
            }
        }
        fake.authorization(td("authorizationStateReady"))
        await("contacts") { account.state.value.contacts.map { it.name } == listOf("P1", "P2") }
        fake.authorization(td("authorizationStateClosed"))
        await("new client") { fake.clients == 2 }
        assertFalse("private data in the log", Regex("15155501|abcdef|P1").containsMatchIn(logged))
    }

    @Test fun `with the key of the app signing in starts with the phone`() {
        val keys = object : KeyStore { override var key: ApiKey? = null }
        val account = TelegramAccount(scope, client, keys, "/dir", "phone", "1", ApiKey(77, "f".repeat(32)), {}, log)
        fun at(step: LoginStep) = await("$step") { account.state.value.step == step }
        account.start()
        fake.authorization(td("authorizationStateWaitTdlibParameters"))
        assertEquals(77, fake.next("setTdlibParameters").getInt("api_id"))
        fake.authorization(td("authorizationStateWaitPhoneNumber"))
        at(LoginStep.PHONE)
        for (written in listOf("+49 151 55501", "0049 151 55501", "4915155501")) {
            account.setPhone(written)
            assertEquals("+4915155501", fake.next("setAuthenticationPhoneNumber").getString("phone_number"))
        }

        val sms = JSONObject().put("type", td("authenticationCodeTypeSms", "length" to 5)).put("next_type", td("authenticationCodeTypeCall"))
        fake.authorization(td("authorizationStateWaitCode", "code_info" to sms))
        await("resend") { account.state.value.canResend }
        account.resendCode()
        fake.next("resendAuthenticationCode")
        account.setCode(" 12-345 ")
        assertEquals("12345", fake.next("checkAuthenticationCode").getString("code"))
        account.changePhone()
        at(LoginStep.PHONE)

        // Somebody with an own key can still use it, and go back.
        account.changeKey()
        fake.next("close")
        fake.authorization(td("authorizationStateWaitTdlibParameters"))
        at(LoginStep.KEY)
        account.setKey("123", "0".repeat(32))
        assertEquals(123, fake.next("setTdlibParameters").getInt("api_id"))
        account.changeKey()
        fake.authorization(td("authorizationStateWaitTdlibParameters"))
        await("no stored key") { keys.key == null && account.state.value.step == LoginStep.KEY }
        account.useBuiltInKey()
        assertEquals(77, fake.next("setTdlibParameters").getInt("api_id"))
        assertFalse(account.ownKey.value)

        // From the menu, when already past the first step: TDLib has to start again.
        fake.answer = { if (it.type == "getContacts") td("users", "user_ids" to JSONArray()) else null }
        fake.authorization(td("authorizationStateReady"))
        at(LoginStep.READY)
        assertFalse(account.setKey("abc", "1"))
        fake.requests.clear()
        assertTrue(account.setKey("456", "1".repeat(32)))
        fake.next("close")
        fake.authorization(td("authorizationStateWaitTdlibParameters"))
        assertEquals(456, fake.next("setTdlibParameters").getInt("api_id"))
        assertTrue(account.ownKey.value)
        assertFalse("the key in the log", Regex("ffff|1111").containsMatchIn(logged))
        assertEquals("ApiKey", "${keys.key}")
    }

    @Test fun `the built-in key is unpacked`() {
        val bytes = byteArrayOf(0, 1, 0xE2.toByte(), 0x40) + ByteArray(16) { (it * 17).toByte() }
        val key = BuiltInKey.unpack(bytes)
        assertEquals(123456, key.id)
        assertEquals("00112233445566778899aabbccddeeff", key.hash)
    }

    @Test fun `speech is cut into frames and silence fills the gaps`() = runTest(UnconfinedTestDispatcher()) {
        val sound = OutgoingSound(4)
        assertArrayEquals(ByteArray(8), sound.frame())
        val said = async { sound.say(Pcm(FloatArray(6) { 1f }, 48_000)) }
        assertEquals(4, sound.frame().count { it == 127.toByte() })
        assertFalse(said.isCompleted)
        assertEquals(2, sound.frame().count { it == 127.toByte() })
        said.await()
        assertArrayEquals(ByteArray(8), sound.frame())

        val interrupted = async { sound.say(Pcm(FloatArray(60) { 1f }, 48_000)) }
        interrupted.cancel()
        assertArrayEquals(ByteArray(8), sound.frame())
        val unfinished = async { sound.say(Pcm(FloatArray(60), 48_000)) }
        sound.close()
        unfinished.await()
        sound.say(Pcm(FloatArray(60), 48_000))
    }

    @Test fun `incoming bytes become samples`() {
        val chunks = mutableListOf<FloatArray>()
        val collector = Chunks(3) { chunks += it }
        collector.add(byteArrayOf(0, 64, 0, -64))
        collector.add(byteArrayOf(-1, 127, 0, 0))
        assertArrayEquals(floatArrayOf(0.5f, -0.5f, 0.99997f), chunks.single(), 1e-4f)
    }

    @Test fun `both kinds of servers are understood`() {
        fun server(type: JSONObject) = JSONObject().put("id", "9007199254740993").put("ip_address", "1.2.3.4").put("ipv6_address", "").put("port", 443).put("type", type)
        val array = JSONArray()
            .put(server(td("callServerTypeTelegramReflector", "peer_tag" to "tag", "is_tcp" to true)))
            .put(server(td("callServerTypeWebrtc", "username" to "u", "password" to "p", "supports_turn" to true, "supports_stun" to false)))
        val (reflector, turn) = NtgMedia.servers(array, String::toByteArray)
        assertEquals(9007199254740993, reflector.id)
        assertEquals("tag" to true, String(reflector.peer_tag) to reflector.tcp)
        assertEquals("u" to true, turn.username to turn.turn)
        assertEquals(null, turn.peer_tag)
    }
}
