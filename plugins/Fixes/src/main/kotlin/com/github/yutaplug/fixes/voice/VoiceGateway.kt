package com.github.yutaplug.fixes.voice

import android.os.SystemClock
import com.aliucord.Logger
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * State of one Discord 126.21 voice gateway socket (b.a.q.n0.a, "RtcControlSocket"): speaks voice gateway v8 to
 * Discord while the app's own code still sees v5, runs DAVE, and points the voice engine at a [Relay].
 */
internal class VoiceGateway(private val socket: b.a.q.n0.a) : DaveSession.Output {
    @Volatile private var lastSeq = -1

    private var selfUserId = 0L
    private var channelId = 0L

    /** The DAVE/MLS group of a stream's connection; 0 on a call, whose group is its channel. */
    private var streamGroupId = 0L

    /** Others' video SSRCs announced on this connection (the streamer's, on a stream). */
    private val streamVideo = LinkedHashSet<Int>()

    /** Whether the session description arrived, after which the server takes Media Sink Wants. */
    private var sessionReady = false

    /** Whether the streamer's video is on, from their latest Video event. */
    private var streamVideoOn = false

    /** When the stream's video was first asked for, 0 before. */
    private var videoAskedAt = 0L

    /** The codecs the server was told, and the app's own H264 entry, kept back unless a stream needs it. */
    @Volatile private var sentCodecs: JSONArray? = null

    @Volatile private var h264: JSONObject? = null

    /** The formats the server was told besides VP8. */
    @Volatile private var offered = ""

    private var keys: MediaKeys? = null
    private var relay: Relay? = null
    private var dave: DaveSession? = null

    private var serverModes: List<String> = emptyList()
    private var serverMode: String? = null
    private var videoCodec: String? = null
    private val localKey = ByteArray(32).also { SecureRandom().nextBytes(it) }

    private val startedAt = System.currentTimeMillis()

    fun log(msg: String) = logger.info(msg)

    private fun ensureIds() {
        if (selfUserId != 0L && channelId != 0L) return
        try {
            for (l in socket.q) {
                if (l is b.a.q.h0) {
                    val rtc = l.a
                    channelId = rtc.P
                    selfUserId = rtc.T
                    // A stream's own connection (type Stream(senderId)) uses a group of its own: its media session
                    // ID, one less than the stream's rtc_server_id. Calls use the channel ID.
                    if (rtc.X is com.discord.rtcconnection.RtcConnection.d.b) {
                        rtc.S.toLongOrNull()?.let { streamGroupId = it - 1 }
                    }
                }
            }
        } catch (e: Throwable) {
            log("couldn't read the call's channel/user: $e")
        }
    }

    // region incoming

    /** Rewrites a v8 text message for the app's v5 code; null drops it. */
    @Synchronized
    fun onText(text: String): String? {
        val o = try {
            JSONObject(text)
        } catch (e: Throwable) {
            return text
        }
        if (o.has("seq") && !o.isNull("seq")) lastSeq = o.optInt("seq", lastSeq)
        val op = o.optInt("op", -1)
        val d = o.optJSONObject("d")
        try {
            when (op) {
                OP_READY -> if (d != null) onReady(d)
                OP_SESSION_DESCRIPTION -> if (d != null) onDescription(d)
                OP_SPEAKING -> if (d != null) {
                    val uid = jLong(d, "user_id")
                    if (uid != 0L) keys?.mapSsrc(d.optInt("ssrc"), uid)
                }
                OP_HEARTBEAT_ACK -> if (d != null) o.put("d", d.opt("t"))
                OP_HELLO -> if (d != null) d.put("heartbeat_interval", d.optDouble("heartbeat_interval", 13750.0).toLong())
                OP_VIDEO -> if (d != null) {
                    val uid = jLong(d, "user_id")
                    if (uid != 0L) {
                        keys?.mapSsrc(d.optInt("audio_ssrc"), uid)
                        keys?.mapSsrc(d.optInt("video_ssrc"), uid)
                    }
                    mapRtx(d.optInt("video_ssrc"), d.optInt("rtx_ssrc"))
                    d.optJSONArray("streams")?.let { streams ->
                        for (i in 0 until streams.length()) {
                            val s = streams.optJSONObject(i) ?: continue
                            if (uid != 0L) keys?.mapSsrc(s.optInt("ssrc"), uid)
                            mapRtx(s.optInt("ssrc"), s.optInt("rtx_ssrc"))
                            if (uid != selfUserId) streamVideo.add(s.optInt("ssrc"))
                        }
                    }
                    if (uid != selfUserId) {
                        streamVideo.add(d.optInt("video_ssrc"))
                        streamVideoOn = isVideoOn(d)
                    }
                    if (streamGroupId != 0L && sessionReady) wantStreamVideo()
                }
                // The app reads this as a map of numbers, but servers now add objects to it (`pixelCounts`). Gson
                // then throws on the media engine's thread, which kills that thread (or the app): after that every
                // media call runs on the wrong thread ("oops! not called on the MediaEngineExecutor"), so streams
                // never load and the call breaks. Keep only the numbers.
                OP_MEDIA_SINK_WANTS -> if (d != null) {
                    val notNumbers = ArrayList<String>()
                    val names = d.keys()
                    while (names.hasNext()) {
                        val name = names.next()
                        if (d.opt(name) !is Number) notNumbers.add(name)
                    }
                    for (name in notNumbers) d.remove(name)
                }
                OP_CLIENTS_CONNECT -> {
                    val ids = d?.optJSONArray("user_ids")
                    val list = ArrayList<Long>()
                    if (ids != null) for (i in 0 until ids.length()) parseLong(ids.opt(i))?.let { list.add(it) }
                    KeyRatchet.withSuite { dave?.onClientsConnect(list) }
                    return null
                }
                OP_CLIENT_DISCONNECT -> if (d != null) {
                    val uid = jLong(d, "user_id")
                    KeyRatchet.withSuite { dave?.onClientDisconnect(uid) }
                    keys?.removeUser(uid)
                }
                DaveSession.OP_PREPARE_TRANSITION -> {
                    if (d != null) KeyRatchet.withSuite { dave?.onPrepareTransition(d.optInt("transition_id"), d.optInt("protocol_version")) }
                    return null
                }
                DaveSession.OP_EXECUTE_TRANSITION -> {
                    if (d != null) KeyRatchet.withSuite { dave?.onExecuteTransition(d.optInt("transition_id")) }
                    return null
                }
                DaveSession.OP_PREPARE_EPOCH -> {
                    if (d != null) KeyRatchet.withSuite { dave?.onPrepareEpoch(d.optLong("epoch"), d.optInt("protocol_version")) }
                    return null
                }
                else -> if (op >= 16) return null // v8-only events the app doesn't know
            }
        } catch (e: Throwable) {
            log("handling op $op failed: $e")
            logger.error(e)
        }
        return o.toString()
    }

    private fun onReady(d: JSONObject) {
        ensureIds()
        val ip = d.getString("ip")
        val port = d.getInt("port")
        val ssrc = d.getInt("ssrc")
        val modes = ArrayList<String>()
        d.optJSONArray("modes")?.let { for (i in 0 until it.length()) modes.add(it.optString(i)) }
        serverModes = modes
        serverMode = PacketCipher.SERVER_MODES.firstOrNull { modes.contains(it) }
        if (serverMode == null) log("no supported encryption mode in $modes")

        relay?.close()
        keys?.clear()
        val k = MediaKeys(selfUserId)
        keys = k
        val groupId = if (streamGroupId != 0L) streamGroupId else channelId
        if (streamGroupId != 0L) log("stream connection, DAVE group $groupId")
        dave = KeyRatchet.withSuite { DaveSession(selfUserId, groupId, k, this) { log(it) } }
        val r = Relay(ip, port, ssrc, k) { log(it) }
        relay = r
        videoAskedAt = 0L
        offered = ""
        if (streamGroupId != 0L) {
            r.switchEngineVideo = ::switchEngineVideo
            r.everySecond = ::offerOtherVideo
        }
        // our own video streams and their RTX SSRCs
        d.optJSONArray("streams")?.let { streams ->
            for (i in 0 until streams.length()) {
                val s = streams.optJSONObject(i) ?: continue
                mapRtx(s.optInt("ssrc"), s.optInt("rtx_ssrc"))
            }
        }
        log("READY: media server $ip:$port, ssrc $ssrc, modes $modes, relay on 127.0.0.1:${r.localPort}")
        d.put("ip", "127.0.0.1")
        d.put("port", r.localPort)
    }

    private fun mapRtx(media: Int, rtx: Int) {
        if (media != 0 && rtx != 0) relay?.rtxToMedia?.put(rtx, media)
    }

    private fun onDescription(d: JSONObject) {
        val mode = d.optString("mode")
        val arr = d.optJSONArray("secret_key")
        val key = ByteArray(arr?.length() ?: 0)
        for (i in key.indices) key[i] = arr!!.optInt(i).toByte()
        val r = relay
        if (r != null) {
            r.setServerKey(mode, key)
            r.setLocalKey(localKey)
        }
        val version = d.optInt("dave_protocol_version", 0)
        videoCodec = if (d.isNull("video_codec")) null else d.optString("video_codec")
        log("session description: mode $mode, video ${videoCodec ?: "none"}, DAVE version $version")
        d.put("mode", PacketCipher.XSALSA20_LITE)
        val local = JSONArray()
        for (b in localKey) local.put(b.toInt() and 0xFF)
        d.put("secret_key", local)
        keys?.encryptor?.passthrough = version == 0
        keys?.passthroughDefault = version == 0
        KeyRatchet.withSuite { dave?.onSelectProtocolAck(version) }
        sessionReady = true
        if (streamGroupId != 0L) wantStreamVideo()
    }

    /**
     * Asks the stream's media server for the streamer's video (Media Sink Wants, op 15). Viewers have to ask for it now,
     * but Discord 126.21 only does that on calls (its stream connections have no sink wants manager), so the server
     * sent nothing and the stream kept loading. Asks for the highest quality of every video stream, like newer Discord
     * does for a stream that's open.
     */
    private fun wantStreamVideo() {
        val wants = JSONObject().put("any", 100)
        for (ssrc in streamVideo) if (ssrc != 0) wants.put(ssrc.toString(), 100)
        sendJson(OP_MEDIA_SINK_WANTS, wants)
        if (videoAskedAt == 0L) videoAskedAt = SystemClock.elapsedRealtime()
        log("asked for the stream's video: $wants")
    }

    private fun isVideoOn(video: JSONObject): Boolean {
        val streams = video.optJSONArray("streams")
        if (streams == null || streams.length() == 0) return video.optInt("video_ssrc") != 0
        for (i in 0 until streams.length()) if (streams.optJSONObject(i)?.optBoolean("active") == true) return true
        return false
    }

    /**
     * Streams come in VP8, the one format the server is told at first. A streamer whose app can't send VP8 has nothing
     * for us then, and the server sends no video at all. So when none came for a while though the stream's video is on,
     * tell the server (Session Update, op 14) that H264 is fine too, and when that doesn't help either, H265. Streams
     * that work never get here.
     */
    @Synchronized
    private fun offerOtherVideo() {
        val r = relay ?: return
        if (!streamVideoOn || videoAskedAt == 0L || r.videoReceived > 0 || r.h265Offered) return
        val waited = SystemClock.elapsedRealtime() - videoAskedAt
        val sent = sentCodecs ?: return
        val own = h264
        if (offered.isEmpty()) {
            if (waited < NO_VIDEO_MS) return
            if (own == null) {
                offered = "nothing else"
                log("the stream sends no VP8 video, and this phone can't decode H264")
                return
            }
            r.h264RtxPayloadType = own.optInt("rtx_payload_type", -1)
            r.h264PayloadType = own.optInt("payload_type", -1)
            offered = "H264"
            offer(sent, own)
        } else if (offered == "H264" && waited >= 2 * NO_VIDEO_MS && own != null) {
            if (!H265Decoder.isSupported) {
                offered = "H264, no H265 decoder"
                log("the stream sends no H264 video either, and this phone can't decode H265")
                return
            }
            val h265 = JSONObject().put("name", Relay.H265).put("type", "video").put("priority", 3)
                .put("payload_type", Relay.H265_PAYLOAD_TYPE).put("rtx_payload_type", Relay.H265_RTX_PAYLOAD_TYPE)
                .put("encode", false).put("decode", true)
            r.h265Offered = true
            offered = "H264 and H265"
            offer(sent, own, h265)
        }
    }

    private fun offer(sent: JSONArray, vararg more: JSONObject) {
        val codecs = JSONArray()
        for (i in 0 until sent.length()) codecs.put(sent.opt(i))
        for (codec in more) codecs.put(codec)
        sendJson(OP_SESSION_UPDATE, JSONObject().put("codecs", codecs))
        log("the stream sends no video, offered $offered too")
        wantStreamVideo()
    }

    /**
     * Makes the engine decode [codec]: it has one video decoder, set by the session description. Runs where the app sets
     * it, and waits a moment so the first frames don't reach the engine before it's ready for them. H265 is H264 to the
     * engine, with [H265Decoder] as its decoder, so going between those two takes a detour to get a new decoder.
     */
    private fun switchEngineVideo(codec: String) {
        log("the stream's video is $codec")
        val done = CountDownLatch(1)
        socket.H.l.execute {
            try {
                H265Decoder.wanted = codec == Relay.H265
                for (listener in socket.q) {
                    listener.a("opus", Relay.VP8)
                    if (codec != Relay.VP8) listener.a("opus", Relay.H264)
                }
            } catch (e: Throwable) {
                logger.error("couldn't switch the engine to $codec", e)
            } finally {
                done.countDown()
            }
        }
        done.await(300, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    fun onBinary(bytes: ByteArray) {
        if (bytes.size < 3) return
        lastSeq = Bytes.u16(bytes, 0)
        val op = Bytes.u8(bytes, 2)
        val payload = bytes.copyOfRange(3, bytes.size)
        val s = dave ?: return
        try {
            // The MLS suite's hashing isn't thread safe; see KeyRatchet.withSuite.
            KeyRatchet.withSuite {
                when (op) {
                    DaveSession.OP_MLS_EXTERNAL_SENDER -> s.onExternalSender(payload)
                    DaveSession.OP_MLS_PROPOSALS -> s.onProposals(payload)
                    DaveSession.OP_MLS_ANNOUNCE_COMMIT ->
                        s.onAnnounceCommit(Bytes.u16(payload, 0), payload.copyOfRange(2, payload.size))
                    DaveSession.OP_MLS_WELCOME -> s.onWelcome(Bytes.u16(payload, 0), payload.copyOfRange(2, payload.size))
                    else -> log("unknown binary op $op")
                }
            }
        } catch (e: Throwable) {
            log("binary op $op failed: $e")
            logger.error(e)
        }
    }

    // endregion

    // region outgoing

    /** Sends [op] ourselves in v8 form; false lets the app send it unchanged. */
    fun outgoing(op: Int, payload: Any?): Boolean {
        val d: Any = when (op) {
            OP_IDENTIFY -> toJson(payload).also {
                it.put("max_dave_protocol_version", MAX_DAVE_VERSION)
                ensureIds()
                if (selfUserId == 0L) selfUserId = jLong(it, "user_id")
                // The app sends its user ID as a JSON number, too big for a double. Region endpoints like
                // enam.discord.media closed the socket with 1011 right after such an Identify, before READY.
                // Snowflakes are strings in the protocol, so send it as one.
                if (selfUserId != 0L) it.put("user_id", selfUserId.toString())
                if (channelId != 0L && !it.has("channel_id")) it.put("channel_id", channelId.toString())
            }
            OP_SELECT_PROTOCOL -> selectProtocol(toJson(payload))
            OP_HEARTBEAT -> JSONObject().put("t", parseLong(payload) ?: System.currentTimeMillis()).put("seq_ack", lastSeq)
            OP_RESUME -> toJson(payload).put("seq_ack", lastSeq)
            else -> return false
        }
        sendJson(op, d)
        return true
    }

    private fun selectProtocol(json: JSONObject): JSONObject {
        val r = relay
        val data = json.optJSONObject("data") ?: JSONObject().also { json.put("data", it) }
        if (r != null) {
            if (!r.awaitDiscovery(5000)) log("sending SELECT_PROTOCOL without a discovered address")
            r.externalAddress?.let { data.put("address", it) }
            if (r.externalPort != 0) data.put("port", r.externalPort)
        }
        serverMode?.let { data.put("mode", it) }
        json.optJSONArray("codecs")?.let { codecs ->
            // Only VP8 video: every phone decodes it, and sending H264 with DAVE needs NAL unit rewriting. Receiving
            // H264 and H265 works, but they're only offered to streams that need it (offerOtherVideo).
            val kept = JSONArray()
            for (i in 0 until codecs.length()) {
                val c = codecs.optJSONObject(i) ?: continue
                val name = c.optString("name")
                when {
                    name == "opus" -> {
                        r?.opusPayloadType = c.optInt("payload_type", 120)
                        kept.put(c)
                    }
                    name == "VP8" -> { // the engine upper-cases its codec names
                        r?.videoPayloadType = c.optInt("payload_type", -1)
                        r?.videoRtxPayloadType = if (c.isNull("rtx_payload_type")) -1 else c.optInt("rtx_payload_type", -1)
                        c.put("priority", 1)
                        kept.put(c)
                    }
                    name == "H264" && !c.isNull("rtx_payload_type") -> // the engine refuses a codec without RTX
                        h264 = JSONObject(c.toString()).put("priority", 2).put("encode", false).put("decode", true)
                    c.optString("type") != "video" -> kept.put(c)
                }
            }
            json.put("codecs", kept)
            sentCodecs = kept
        }
        return json
    }

    private fun toJson(payload: Any?): JSONObject = JSONObject(socket.n.m(payload))

    private fun sendJson(op: Int, d: Any) {
        val text = JSONObject().put("op", op).put("d", d).toString()
        val ws = socket.s ?: run {
            log("can't send op $op: no websocket")
            return
        }
        socket.h("sending (v8 op $op): $text")
        ws.a(text)
    }

    override fun sendJson(op: Int, data: JSONObject) = sendJson(op, data as Any)

    /** okhttp's send(ByteString) was stripped from Discord's build, so queue the binary frame like it would. */
    override fun sendBinary(op: Int, payload: ByteArray) {
        val ws = socket.s as? f0.e0.n.d ?: run {
            log("can't send binary op $op: no websocket")
            return
        }
        val bytes = ByteArray(payload.size + 1)
        bytes[0] = op.toByte()
        System.arraycopy(payload, 0, bytes, 1, payload.size)
        synchronized(ws) {
            if (ws.p || ws.m) return
            ws.l += bytes.size.toLong()
            ws.k.add(f0.e0.n.d.b(2, ByteString(bytes)))
            ws.l()
        }
    }

    // endregion

    fun close() {
        relay?.close()
        relay = null
        keys?.clear()
        keys = null
        dave = null
    }

    fun status(): String {
        val r = relay
        val k = keys
        val s = dave
        val sb = StringBuilder()
        sb.append("Channel ").append(channelId).append(", up ").append((System.currentTimeMillis() - startedAt) / 1000).append("s\n")
        sb.append("Server modes: ").append(serverModes).append(" -> ").append(serverMode ?: "none").append('\n')
        if (s != null) {
            sb.append("DAVE v").append(s.protocolVersion).append(", group ")
                .append(if (s.established) "established (epoch ${s.epoch})" else "not established").append('\n')
            s.privacyCode?.let { sb.append("Privacy code: ").append(it).append('\n') }
            s.lastError?.let { sb.append("Last error: ").append(it).append('\n') }
        }
        if (r != null) {
            // Never the address itself: it's the user's IP, and people post this status when they ask for help.
            sb.append("External address: ").append(if (r.externalAddress != null) "found" else "not found").append('\n')
            sb.append("Engine layout: ").append(r.localLayout).append('\n')
            sb.append("Sent: ").append(r.sentToServer).append(" of ").append(r.engineIn).append(" engine packets")
                .append(" (unreadable ").append(r.engineUnreadable).append(", no key ").append(r.droppedNoKey)
                .append(", not audio ").append(r.droppedOther).append(")\n")
            if (r.otherPayloadTypes.isNotEmpty()) sb.append("Other payload types: ").append(r.otherPayloadTypes).append('\n')
            sb.append("Received: ").append(r.deliveredToEngine).append(" delivered of ").append(r.serverInCount)
                .append(" (unreadable ").append(r.serverUnreadable).append(")\n")
            sb.append("Video codec: ").append(videoCodec ?: "?")
                .append(
                    when {
                        r.engineVideoCodec != Relay.VP8 -> " (receiving ${r.engineVideoCodec}), "
                        offered.isNotEmpty() -> " (offered $offered), "
                        else -> ", "
                    },
                )
                .append(r.videoStats).append('\n')
        }
        if (k != null) {
            sb.append("Frames: ").append(k.encryptor.encrypted).append(" encrypted, ").append(k.decrypted)
                .append(" decrypted, ").append(k.decryptFailed).append(" failed, ").append(k.droppedPlain)
                .append(" unencrypted dropped")
        }
        return sb.toString()
    }

    companion object {
        val logger = Logger("Fixes/DaveVoice")

        const val MAX_DAVE_VERSION = 1

        const val OP_IDENTIFY = 0
        const val OP_SELECT_PROTOCOL = 1
        const val OP_READY = 2
        const val OP_HEARTBEAT = 3
        const val OP_SESSION_DESCRIPTION = 4
        const val OP_SPEAKING = 5
        const val OP_HEARTBEAT_ACK = 6
        const val OP_RESUME = 7
        const val OP_HELLO = 8
        const val OP_CLIENTS_CONNECT = 11
        const val OP_VIDEO = 12
        const val OP_CLIENT_DISCONNECT = 13
        const val OP_SESSION_UPDATE = 14
        const val OP_MEDIA_SINK_WANTS = 15

        /** How long a stream's video may take to start before another format is offered. */
        const val NO_VIDEO_MS = 5000L

        fun parseLong(v: Any?): Long? = when (v) {
            is Number -> v.toLong()
            is String -> try {
                java.lang.Long.parseLong(v)
            } catch (e: NumberFormatException) {
                null
            }
            else -> null
        }

        fun jLong(o: JSONObject, key: String) = parseLong(o.opt(key)) ?: 0L
    }
}
