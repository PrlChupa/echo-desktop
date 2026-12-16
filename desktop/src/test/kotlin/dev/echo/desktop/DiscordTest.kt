package dev.echo.desktop

import dev.echo.player.data.Track
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DiscordTest {
    private val minor = Track("abc123", "Minor", "Miyagi & Andy Panda", 200, "https://lh3.googleusercontent.com/cover=w544-h544")

    private fun playing(track: Track = minor, positionMs: Long = 0, lengthMs: Long = 200_000, playing: Boolean = true) =
        PlayerState(queue = listOf(track), index = 0, playing = playing, positionMs = positionMs, lengthMs = lengthMs)

    /** Frames Discord would send: each its opcode, its length and its JSON, little-endian. */
    private fun frames(vararg frames: Pair<Int, String>): ByteArray {
        val out = ByteArrayOutputStream()
        frames.forEach { (op, json) -> out.write(DiscordIpc.encode(op, json)) }
        return out.toByteArray()
    }

    /** Splits what was written back into frames. */
    private fun written(bytes: ByteArray): List<Pair<Int, JSONObject>> {
        val pipe = StreamPipe(ByteArrayInputStream(bytes), ByteArrayOutputStream())
        val list = mutableListOf<Pair<Int, JSONObject>>()
        var left = bytes.size
        while (left > 0) {
            val (op, json) = DiscordIpc.read(pipe)
            list += op to JSONObject(json)
            left -= 8 + json.toByteArray().size
        }
        return list
    }

    @Test
    fun frameIsOpcodeLengthAndUtf8Json() {
        val bytes = DiscordIpc.encode(1, """{"a":"ё"}""")
        val head = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, head.int)
        assertEquals(10, head.int) // "ё" is two bytes
        assertEquals("""{"a":"ё"}""", String(bytes, 8, bytes.size - 8, Charsets.UTF_8))
        assertEquals(listOf(1, 0, 0, 0, 10, 0, 0, 0), bytes.take(8).map { it.toInt() })
    }

    @Test(expected = IOException::class)
    fun absurdLengthIsAnError() {
        val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(-5).array()
        DiscordIpc.read(StreamPipe(ByteArrayInputStream(bytes), ByteArrayOutputStream()))
    }

    @Test
    fun handshakeThenActivity() {
        val out = ByteArrayOutputStream()
        val answers = frames(
            1 to """{"cmd":"DISPATCH","evt":"READY","data":{"v":1}}""",
            3 to """{"ping":1}""", // a ping on the way is answered
            1 to """{"cmd":"SET_ACTIVITY","nonce":"1","data":{}}""",
        )
        val connection = DiscordConnection.handshake(StreamPipe(ByteArrayInputStream(answers), out), "42")
        connection.setActivity(JSONObject().put("type", 2), 777)
        val sent = written(out.toByteArray())
        assertEquals(3, sent.size)
        assertEquals(0, sent[0].first)
        assertEquals(1, sent[0].second.getInt("v"))
        assertEquals("42", sent[0].second.getString("client_id"))
        assertEquals(1, sent[1].first)
        assertEquals("SET_ACTIVITY", sent[1].second.getString("cmd"))
        assertEquals(777L, sent[1].second.getJSONObject("args").getLong("pid"))
        assertEquals(2, sent[1].second.getJSONObject("args").getJSONObject("activity").getInt("type"))
        assertEquals(4, sent[2].first) // the pong
    }

    @Test(expected = IOException::class)
    fun refusedHandshakeIsAnError() {
        val answers = frames(2 to """{"code":4000,"message":"Invalid Client ID"}""")
        DiscordConnection.handshake(StreamPipe(ByteArrayInputStream(answers), ByteArrayOutputStream()), "bad")
    }

    @Test
    fun clearingSendsNullActivity() {
        val out = ByteArrayOutputStream()
        val answers = frames(1 to """{"evt":"READY"}""", 1 to """{"cmd":"SET_ACTIVITY"}""")
        DiscordConnection.handshake(StreamPipe(ByteArrayInputStream(answers), out), "42").setActivity(null, 1)
        val args = written(out.toByteArray())[1].second.getJSONObject("args")
        assertTrue(args.has("activity") && args.isNull("activity"))
    }

    @Test
    fun activityFromPlayingTrack() {
        val presence = Presence.of(playing(positionMs = 30_000), nowMs = 1_000_000)!!
        assertEquals(970_000L, presence.startMs)
        assertEquals(1_170_000L, presence.endMs)
        val a = presence.toActivity("Listen on YouTube")
        assertEquals(2, a.getInt("type"))
        assertEquals("Minor", a.getString("details"))
        assertEquals("Miyagi & Andy Panda", a.getString("state"))
        assertEquals(970_000L, a.getJSONObject("timestamps").getLong("start"))
        assertEquals(1_170_000L, a.getJSONObject("timestamps").getLong("end"))
        assertEquals(minor.thumbnail, a.getJSONObject("assets").getString("large_image"))
        assertEquals("Minor", a.getJSONObject("assets").getString("large_text"))
        val button = a.getJSONArray("buttons").getJSONObject(0)
        assertEquals("Listen on YouTube", button.getString("label"))
        assertEquals("https://music.youtube.com/watch?v=abc123", button.getString("url"))
    }

    @Test
    fun nothingWhilePausedOrStopped() {
        assertNull(Presence.of(playing(playing = false), 0))
        assertNull(Presence.of(PlayerState(), 0))
    }

    @Test
    fun lengthFallsBackToTheTracksThenToNone() {
        assertEquals(200_000L, Presence.of(playing(lengthMs = 0), 0)!!.endMs)
        val unknown = Presence.of(playing(track = minor.copy(durationSec = 0), lengthMs = 0), 5_000)!!
        assertNull(unknown.endMs)
        assertFalse(unknown.toActivity("x").getJSONObject("timestamps").has("end"))
    }

    @Test
    fun missingCoverFallsBackToTheLogo() {
        for (cover in listOf(null, "", "http://insecure/cover.jpg", "https://" + "a".repeat(300))) {
            val assets = Presence.of(playing(track = minor.copy(thumbnail = cover)), 0)!!.toActivity("x").optJSONObject("assets")
            if (DISCORD_LOGO.isEmpty()) assertNull(assets) else assertEquals(DISCORD_LOGO, assets!!.getString("large_image"))
        }
    }

    @Test
    fun textsFitDiscordsLimits() {
        val long = Track("id", "Ж".repeat(300), "😀".repeat(100), 100, null)
        val a = Presence.of(playing(track = long), 0)!!.toActivity("A very long button label that won't fit")
        val details = a.getString("details")
        val state = a.getString("state")
        assertEquals(128, details.length)
        assertTrue(details.endsWith("…"))
        assertTrue(state.length <= 128)
        assertFalse(Character.isHighSurrogate(state[state.length - 2])) // no half of an emoji before "…"
        assertTrue(a.getJSONArray("buttons").getJSONObject(0).getString("label").length <= 32)
        // One letter is too short for Discord: it gets an invisible second.
        val short = Presence.of(playing(track = Track("id", "X", "Y", 100, null)), 0)!!.toActivity("x")
        assertEquals(2, short.getString("details").length)
        assertEquals("X", short.getString("details").trim('⠀'))
        // No artist: no state at all.
        assertFalse(Presence.of(playing(track = minor.copy(artist = " ")), 0)!!.toActivity("x").has("state"))
    }

    @Test
    fun onlyNewTracksAndSeeksAreChanges() {
        val at = Presence.of(playing(positionMs = 10_000), 100_000)!!
        // Playing on: position and clock move together.
        assertFalse(Presence.of(playing(positionMs = 15_000), 105_000)!!.differsFrom(at))
        assertFalse(Presence.of(playing(positionMs = 16_000), 105_000)!!.differsFrom(at)) // a little drift
        assertTrue(Presence.of(playing(positionMs = 60_000), 105_000)!!.differsFrom(at)) // a seek forward
        assertTrue(Presence.of(playing(positionMs = 0), 105_000)!!.differsFrom(at)) // back to the start
        assertTrue(Presence.of(playing(track = minor.copy(id = "other")), 105_000)!!.differsFrom(at))
        assertTrue(at.differsFrom(null))
    }

    @Test
    fun gateKeepsDiscordsRateLimit() {
        val gate = RateGate(minGapMs = 2_000, windowMs = 20_000, maxInWindow = 5)
        assertEquals(0, gate.waitMs(0))
        gate.sent(0)
        assertEquals(2_000, gate.waitMs(0))
        assertEquals(500, gate.waitMs(1_500))
        for (t in listOf(2_000L, 4_000, 6_000, 8_000)) {
            assertEquals(0, gate.waitMs(t))
            gate.sent(t)
        }
        // Five in the window: the next waits for the first to leave it.
        assertEquals(10_000, gate.waitMs(10_000))
        assertEquals(0, gate.waitMs(20_000))
    }

    /** A Discord on the other end of a fake pipe: answers everything, remembers the activities. */
    private class FakeDiscord {
        val activities = mutableListOf<JSONObject?>()
        var opens = 0
        var up = true

        fun pipe(): IpcPipe? {
            opens++
            if (!up) return null
            return object : IpcPipe {
                private var pending = java.util.ArrayDeque<Byte>()
                override fun write(bytes: ByteArray) {
                    if (!up) throw IOException("gone")
                    val (op, json) = DiscordIpc.read(StreamPipe(ByteArrayInputStream(bytes), ByteArrayOutputStream()))
                    val o = JSONObject(json)
                    val answer = if (op == DiscordIpc.HANDSHAKE) """{"evt":"READY"}""" else {
                        activities += o.getJSONObject("args").optJSONObject("activity")
                        """{"cmd":"SET_ACTIVITY"}"""
                    }
                    DiscordIpc.encode(DiscordIpc.FRAME, answer).forEach { pending.add(it) }
                }

                override fun readFully(bytes: ByteArray) {
                    if (pending.size < bytes.size) throw IOException("nothing to read")
                    for (i in bytes.indices) bytes[i] = pending.removeFirst()
                }

                override fun close() {}
            }
        }
    }

    @Test
    fun presenceFollowsThePlayerAndReconnects() {
        val discord = FakeDiscord()
        var now = 0L
        var on = true
        val presence = DiscordPresence(
            appId = "42", enabled = { on }, buttonLabel = { "Listen" },
            open = discord::pipe, now = { now }, retryMs = 20_000,
        )
        presence.step(playing(positionMs = 0))
        assertEquals(1, discord.activities.size)
        assertEquals("Minor", discord.activities[0]!!.getString("details"))
        // Playing on: nothing new to say.
        now = 5_000
        presence.step(playing(positionMs = 5_000))
        assertEquals(1, discord.activities.size)
        // Paused: cleared, once.
        now = 5_500
        presence.step(playing(positionMs = 5_000, playing = false))
        presence.step(playing(positionMs = 5_000, playing = false))
        assertEquals(2, discord.activities.size)
        assertNull(discord.activities[1])
        now = 7_000
        presence.step(playing(positionMs = 5_000, playing = false))
        assertEquals(2, discord.activities.size)
        // Discord closes: the next update fails quietly, and it's looked for again later.
        discord.up = false
        now = 10_000
        presence.step(playing(positionMs = 5_000))
        val opens = discord.opens
        now = 12_000
        presence.step(playing(positionMs = 7_000))
        assertEquals(opens, discord.opens) // not before the retry time
        discord.up = true
        now = 31_000
        presence.step(playing(positionMs = 26_000))
        assertEquals("Minor", discord.activities.last()!!.getString("details"))
        // Turned off: cleared at once.
        on = false
        now = 40_000
        presence.step(playing(positionMs = 35_000))
        assertNull(discord.activities.last())
    }

    @Test
    fun noAppIdNoDiscord() {
        val discord = FakeDiscord()
        DiscordPresence(appId = "", open = discord::pipe, enabled = { true }, buttonLabel = { "x" }).step(playing())
        assertEquals(0, discord.opens)
    }
}
