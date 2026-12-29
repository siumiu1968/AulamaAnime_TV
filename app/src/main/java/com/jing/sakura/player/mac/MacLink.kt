package com.jing.sakura.player.mac

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.SocketFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

private fun hash(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data)
private fun DataInputStream.block(size: Int) = ByteArray(size).also { readFully(it) }

// One non-exportable signing key per installation. No account details
// or platform device identifiers are sent to the computer.
private fun signChallenge(challenge: ByteArray): Pair<ByteArray,ByteArray> {
    val alias = "aniluma.tv.v1"
    val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    if (!keys.containsAlias(alias)) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256).build()
        KeyPairGenerator.getInstance("EC","AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
    }
    val entry = keys.getEntry(alias,null) as KeyStore.PrivateKeyEntry
    val signature = Signature.getInstance("SHA256withECDSA").run {
        initSign(entry.privateKey)
        update(challenge)
        sign()
    }
    return entry.certificate.publicKey.encoded to signature
}

/** The advertised pin identifies a candidate. Require independent proofs of
 * the same Aulama login, bound to the actual TLS leaf and both nonces. */
internal class MacEndpoint(
    private val network: SocketFactory, private val address: InetSocketAddress,
    val pin: String, private val multiTV: Boolean = false, val handoff: Boolean = false,
    val displayName: ByteArray? = null, val hdrHd: Boolean = false
) {
    init { require(pin.matches(Regex("[0-9a-f]{48}"))) }

    fun connect(register: (Socket) -> Unit): SSLSocket {
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
                throw CertificateException()
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val cert = chain.singleOrNull() ?: throw CertificateException()
                cert.checkValidity()
                val digest = hash(cert.encoded).take(24).joinToString("") { "%02x".format(it.toInt() and 255) }
                if (digest != pin) throw CertificateException()
            }
        }
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val base = network.createSocket()
        try {
            register(base)
            base.connect(address, 4000)
            base.tcpNoDelay = true
            base.soTimeout = 6000
            val peer = tls.socketFactory.createSocket(base, address.address.hostAddress, address.port, true) as SSLSocket
            peer.enabledProtocols = arrayOf("TLSv1.3")
            peer.startHandshake()
            return peer
        } catch (e: Exception) {
            base.close()
            throw e
        }
    }

    // Bind every playback channel (including after a seek) to the TLS
    // certificate, a fresh Aulama check and a signature from this installation.
    suspend fun authenticate(peer: SSLSocket, op: Byte,
                             assistKey: suspend (ByteArray) -> ByteArray): Pair<Mac,ByteArray> {
        val input = DataInputStream(peer.inputStream)
        val output = DataOutputStream(peer.outputStream)
        val nonce = ByteArray(32).also(SecureRandom()::nextBytes)
        output.writeByte(op.toInt())
        output.write(nonce)
        val server = input.block(32)
        val challenge = hash(byteArrayOf(op) + hash(peer.session.peerCertificates.first().encoded) + server + nonce)
        val key = assistKey(challenge)
        check(key.size == 64)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key,"HmacSHA256"))
        output.write(mac.doFinal(byteArrayOf(1) + challenge))
        peer.soTimeout = 14000
        val expected = mac.doFinal(byteArrayOf(2) + challenge)
        if (!MessageDigest.isEqual(expected,input.block(32))) throw IOException()
        val (identity, signature) = signChallenge(challenge)
        check(identity.size == 91 && signature.size in 8..72)
        output.write(identity)
        output.writeByte(signature.size)
        output.write(signature)
        return mac to (challenge + identity)
    }

    // Operation 6 is read-only. Operation 7 revokes only this installation,
    // after the Mac has verified the account and the TV's signature.
    suspend fun pairingReply(remove: Boolean, assistKey: suspend (ByteArray) -> ByteArray): Int =
        connect {}.use { peer ->
            authenticate(peer, if (remove) 7 else 6, assistKey)
            peer.inputStream.read()
        }

    suspend fun pair(register: (Socket) -> Unit, showCode: suspend (String) -> Unit,
                     bound: String?, forPlayback: Boolean = true, priority: Boolean = false,
                     newCode: () -> Int = { SecureRandom().nextInt(1000000) },
                     assistKey: suspend (ByteArray) -> ByteArray): MacTicket {
        require(bound == null || pin == bound)
        connect(register).use { peer ->
            val input = DataInputStream(peer.inputStream)
            // Older Macs use op 4. A busy Mac must not trigger a source
            // replacement on each automatic retry while local playback is fine.
            val preflight = bound != null && multiTV && forPlayback
            val op: Byte = when {
                bound == null -> 3
                preflight && handoff && priority -> 10
                preflight -> 8
                else -> 4
            }
            val (mac, binding) = authenticate(peer, op, assistKey)
            if (bound == null || preflight) requireMacAdmission(input.readUnsignedByte())
            if (bound == null) {
                val code = newCode().toString().padStart(6,'0')
                val expected = mac.doFinal(byteArrayOf(3) + binding + code.toByteArray())
                peer.soTimeout = 95000
                showCode(code)
                var accepted = false
                for (attempt in 1..3) {
                    accepted = MessageDigest.isEqual(expected,input.block(32))
                    peer.outputStream.write(if (accepted) 1 else 0)
                    if (accepted) break
                }
                if (!accepted) throw IOException()
            }
            return MacTicket(this, input.block(32), assistKey)
        }
    }
}

internal class MacTicket(private val endpoint: MacEndpoint, private val key: ByteArray,
                         private val assistKey: suspend (ByteArray) -> ByteArray) {
    val pin get() = endpoint.pin
    val hdrHd get() = endpoint.hdrHd
    private val priority = MacPriority(endpoint.handoff)
    fun requestPriority(playback: Boolean) = priority.request(playback)
    fun videoHeader(word: Int) = priority.header(word)
    private data class Standby(val raw: Socket, val peer: SSLSocket)
    private val idle = java.util.concurrent.atomic.AtomicReference<Standby?>()
    val prepared get() = idle.get() != null

    // Authenticate the real video channel while the user browses. Only MacLink
    // sends the format header and samples, after the source has been validated.
    fun prepareChannel() {
        var raw: Socket? = null
        val peer = open { raw = it }
        val standby = Standby(checkNotNull(raw), peer)
        if (!idle.compareAndSet(null, standby)) standby.raw.close()
    }

    fun discardChannel() {
        idle.getAndSet(null)?.let { runCatching { it.raw.close() } }
    }

    var route: MacRoute? = null
    @Volatile var fastPlayback = false
    @Volatile var lastFrameMs = 0L
    @Volatile var hasVideo = false
    @Volatile var acceptedAtMs: Long? = null
        private set

    suspend fun renew() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { open(renew = true) {}.use { true } }.getOrDefault(false)
    }

    // The Mac admits one handshake at a time. Serialize seeks and lease
    // renewals on the I/O workers, never on the player thread.
    @Synchronized
    fun open(renew: Boolean = false, register: (Socket) -> Unit): SSLSocket {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        if (!renew) idle.getAndSet(null)?.let { standby ->
            try {
                register(standby.raw)
                Log.i("Mac4K", "Using authenticated standby channel")
                return standby.peer
            } catch (e: Exception) {
                standby.raw.close()
                throw e
            }
        }
        val peer = endpoint.connect(register)
        try {
            // Only send the TV name inside an authenticated, paired channel.
            val name = if (renew) null else endpoint.displayName
            val operation = priority.openOperation(renew, named = name != null)
            kotlinx.coroutines.runBlocking { endpoint.authenticate(peer, operation, assistKey) }
            peer.outputStream.write(if (name == null) key else key + name.size.toByte() + name)
            requireMacAdmission(peer.inputStream.read())
            acceptedAtMs = android.os.SystemClock.elapsedRealtime()
            peer.soTimeout = 0 // Pausing playback must not expire a quiet connection.
            return peer
        } catch (e: Exception) {
            peer.close()
            throw e
        }
    }
}

internal class MacTransportException : IOException("Mac stream interrupted")

internal class Picture(val pts: Long, val sync: Boolean, val data: ByteArray)

/** One decoder session per seek. Network and pipe back pressure stay off Media3's playback thread. */
internal class MacLink(
    private val ticket: MacTicket, config: ByteArray, denominator: Int
) : Closeable {
    private val send = java.util.concurrent.ArrayBlockingQueue<Picture>(12)
    // At 48 frames/s the old 36-picture queue covered only 750 ms of jitter.
    // Limit bytes as well as frames. Only the socket reader waits for space.
    private val received = java.util.concurrent.ArrayBlockingQueue<Picture>(96)
    private val receiveBudget = java.util.concurrent.Semaphore(12 * 1024 * 1024)
    private val outstanding = java.util.concurrent.ConcurrentSkipListSet<Long>()
    @Volatile private var raw: Socket? = null
    @Volatile private var closed = false
    @Volatile private var failure: IOException? = null
    @Volatile var setup: ByteArray? = null
        private set
    @Volatile private var writer: Thread? = null
    @Volatile private var ended = false
    private var waitingSince = 0L
    private var submitted = 0
    private var consumed = 0

    private val reader = Thread({
        try {
            openMacVideoChannel(cancelled = { closed }) {
                ticket.open {
                    raw = it
                    if (closed) { it.close(); throw IOException() }
                }
            }.use { peer ->
                val input = DataInputStream(peer.inputStream.buffered(65536))
                writer = Thread({
                    try {
                        val out = DataOutputStream(peer.outputStream.buffered(65536))
                        out.writeInt(ticket.videoHeader(denominator))
                        out.writeInt(config.size)
                        out.write(config)
                        out.flush()
                        while (!closed) {
                            val p = send.take()
                            out.writeLong(p.pts)
                            out.writeInt(p.data.size)
                            out.write(p.data)
                            out.flush()
                            if (p.data.isEmpty()) break
                        }
                    } catch (e: Exception) {
                        if (!closed) Log.w("Mac4K", "Writer failed: ${e.javaClass.simpleName}: ${e.message}")
                        fail()
                    }
                }, "AniLuma AVC").apply { start() }
                val size = input.readInt()
                if (size in -8..-3) requireMacAdmission(-size)
                if (size !in 24..65536) throw IOException("Bad HEVC header size=$size")
                val header = input.block(size)
                if (!header.startCode() || (header[4].toInt() shr 1 and 63) != 32) throw IOException("Invalid HEVC VPS header")
                setup = header
                var first = true
                while (!closed) {
                    val pts = input.readLong()
                    val key = input.readInt()
                    val length = input.readInt()
                    if (length == 0) {
                        if (!ended || outstanding.isNotEmpty()) throw IOException("Premature EOS outstanding=${outstanding.size}")
                        received.put(Picture(0,false,ByteArray(0)))
                        break
                    }
                    if (length !in 6..4194304 || key !in 0..1 || first && key == 0 ||
                        outstanding.pollFirst() != pts) throw IOException("Bad frame pts=$pts key=$key len=$length first=$first")
                    receiveBudget.acquire(length)
                    val bytes = input.block(length)
                    if (!bytes.startCode()) throw IOException("Frame missing start code")
                    ticket.hasVideo = true
                    received.put(Picture(pts,key == 1,bytes))
                    first = false
                }
            }
        } catch (e: Exception) {
            if (!closed) Log.w("Mac4K", "Reader failed: ${e.javaClass.simpleName}: ${e.message}")
            fail(e as? MacAdmissionException)
        }
    }, "AniLuma HEVC")

    init { reader.start() }

    private fun ByteArray.startCode() = this[0].toInt() == 0 && this[1].toInt() == 0 &&
        this[2].toInt() == 0 && this[3].toInt() == 1

    fun room() = !closed && !ended && send.remainingCapacity() > 0 &&
        submitted - consumed < (if (ticket.fastPlayback) 120 else 64)
    fun submit(picture: Picture) {
        // The reader can lose the connection between room() and submit().
        // Keep this on the transport recovery path, not a generic decoder error.
        // Speed can change between reading the upstream sample and submitting it.
        // Honor that reservation even when we just went back to 1x.
        if (closed || ended || send.remainingCapacity() == 0 || submitted - consumed >= 120) {
            failure?.let { throw it }
            error("Mac stream cannot accept a picture")
        }
        if (picture.data.isEmpty()) ended = true
        else {
            if (picture.data.size > 4194304 || submitted == 0 && !picture.sync ||
                !outstanding.add(picture.pts)) throw IOException()
            submitted++
        }
        send.add(picture)
    }
    // Both counters belong to the playback thread. A frame moving between
    // the network and display queues must never change the in-flight count.
    fun next(peek: Boolean) = if (peek) received.peek() else received.poll()?.also {
        consumed++
        receiveBudget.release(it.data.size)
    }
    fun checkProgress(nowMs: Long) {
        failure?.let { throw it }
        if (received.isNotEmpty() || !ended && outstanding.size < 32) waitingSince = 0
        else if (waitingSince == 0L) waitingSince = nowMs
        else if (nowMs - waitingSince > 10000) throw MacTransportException()
    }
    private fun fail(reason: MacAdmissionException? = null) {
        if (!closed) failure = reason ?: MacTransportException()
        close()
    }
    override fun close() {
        closed = true
        writer?.interrupt()
        reader.interrupt()
        runCatching { raw?.close() }
    }
}
