/*
 * AsteroidOSSync
 * Copyright (c) 2026 AsteroidOS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.asteroidos.desk

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.asteroidos.sync.watchmanager.model.Crop
import org.asteroidos.sync.watchmanager.model.PackageState
import org.asteroidos.sync.watchmanager.model.Wallpapers
import org.asteroidos.sync.watchmanager.protocol.Packet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.concurrent.thread

/** Against the watch that live/live.sh makes; nothing without it */
class LiveTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val port = System.getenv("DESK_LIVE_PORT")?.toInt()
    private val exec = System.getenv("DESK_LIVE_EXEC")?.split(' ').orEmpty()
    private val executor = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    private val programs = SystemPrograms()
    private val secrets = object : SecretStore {
        val all = HashMap<String, ByteArray>()
        override fun load(id: String) = all[id]
        override fun save(id: String, secret: ByteArray) = all.set(id, secret)
        override fun remove(id: String) {
            all.remove(id)
        }
    }
    private val keys = Keys(programs, secrets)
    private var network: Network? = null
    private val watches = mutableListOf<Watch>()

    /** What is between: can hold everything back, and break */
    private class Network(private val to: Int) {
        private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val sockets = mutableListOf<Socket>()

        @Volatile
        var held = false

        @Volatile
        var cutAfter = Long.MAX_VALUE
        val port get() = server.localPort

        init {
            thread(isDaemon = true) {
                while (!server.isClosed) try {
                    val near = server.accept()
                    val far = Socket(InetAddress.getLoopbackAddress(), to)
                    synchronized(sockets) { sockets += listOf(near, far) }
                    pass(near, far)
                    pass(far, near)
                } catch (_: IOException) {
                }
            }
        }

        private fun pass(from: Socket, to: Socket) = thread(isDaemon = true) {
            try {
                val bytes = ByteArray(4096)
                var all = 0L
                while (true) {
                    val count = from.getInputStream().read(bytes)
                    if (count < 0) break
                    while (held) Thread.sleep(20)
                    to.getOutputStream().write(bytes, 0, count)
                    all += count
                    if (all > cutAfter) {
                        cutAfter = Long.MAX_VALUE
                        cut()
                    }
                }
            } catch (_: IOException) {
            }
            from.close()
            to.close()
        }

        fun cut() = synchronized(sockets) {
            sockets.forEach(Socket::close)
            sockets.clear()
        }

        fun close() {
            server.close()
            cut()
        }
    }

    private fun on(watch: String): String {
        val out = programs.run(exec + listOf("sh", "-ec", watch), ByteArray(0), emptyMap())
        assertEquals(watch + out.errors, 0, out.status)
        return out.text
    }

    private val authorized = mutableListOf<String>()

    private fun authorize(vararg lines: String) {
        on("cat > /run/fresh/ssh/watchman <<'K'\n${lines.joinToString("\n")}\nK\nchmod 644 /run/fresh/ssh/watchman")
    }

    private fun pairer(name: String) = Pairer(programs, keys, Pairings(folder.root.toPath().resolve(name)), comment = name)

    private suspend fun paired(name: String): Pairing {
        val pairer = pairer(name)
        authorized += pairer.key()
        authorize(*authorized.toTypedArray())
        val address = Address("127.0.0.1", network!!.port)
        val typed = on("ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub").split(' ')[1]
        return pairer.pair(address, pairer.scan(address), typed)!!
    }

    private fun watch(pairing: Pairing, name: String = "a"): Watch {
        val root = folder.root.toPath().resolve("data-$name")
        return Watch(scope, pairing, SshConnector(keys), FileResults(root.resolve("results")), PickedFiles(root.resolve("files"))).also { watches += it }
    }

    private suspend fun <T> StateFlow<T>.until(seconds: Long = 60, what: (T) -> Boolean): T = withTimeout(seconds * 1000) { first(what) }

    private suspend fun <T> ui(block: suspend () -> T) = withContext(scope.coroutineContext) { block() }

    private suspend fun on(watch: Watch) {
        ui { watch.connect() }
        watch.state.until { it == Connection.On }
    }

    private suspend fun off(watch: Watch): Trouble? {
        ui { watch.connect() }
        return (watch.state.until { it is Connection.Off && it.trouble != null } as Connection.Off).trouble
    }

    private fun live(block: suspend CoroutineScope.() -> Unit) = runBlocking { block() }

    /** What is left of a connection on this computer: agents, files */
    private fun left() = Files.list(Path.of(System.getenv("XDG_RUNTIME_DIR"))).use { all -> all.filter { it.fileName.toString().startsWith("asteroid-desk") }.toList() }

    @Before
    fun begin() {
        assumeTrue(port != null)
        network = Network(port!!)
        on("systemctl reset-failed; systemctl start watch-packaged; rm -f /run/fresh/ssh/watchman")
    }

    @After
    fun end() {
        network?.close() ?: return
        live { ui { watches.forEach(Watch::close) } }
        scope.cancel()
        executor.shutdown()
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (left().isNotEmpty() && System.nanoTime() < until) Thread.sleep(100)
        assertEquals(emptyList<Path>(), left())
    }

    @Test
    fun pairing() = live {
        val pairer = pairer("me")
        val address = Address("127.0.0.1", network!!.port)
        val answered = pairer.scan(address)
        assertNull(pairer.pair(address, answered, "SHA256:" + "A".repeat(43)))
        val typed = on("ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub").split(' ')[1]
        val pairing = pairer.pair(address, answered, typed.take(7 + 12))!!
        pairer.key()
        val watch = watch(pairing)
        assertEquals(Trouble.KEY_REFUSED, off(watch))
        authorize(pairer.key())
        on(watch)
        assertEquals(setOf(Packet.SETTINGS, Packet.FILES), watch.services.value)
        val schema = watch.settings.schema.until { it != null }!!
        assertNull(schema.pages.find { it.id == "ssh" })
        watch.packages.packages.until { it != null }
        // The key goes: what there is goes on, the next one is refused
        authorize("")
        ui { watch.settings.set("units.h12", true) }
        watch.settings.schema.until { it?.field("units.h12")?.value == true }
        network!!.cut()
        assertEquals(Trouble.KEY_REFUSED, (watch.state.until { it is Connection.Off } as Connection.Off).trouble)
    }

    @Test
    fun twoComputers() = live {
        val one = watch(paired("one"), "one")
        val two = watch(paired("two"), "two")
        on(one)
        on(two)
        for (value in listOf(true, false, true)) {
            ui { one.settings.set("units.h12", value) }
            two.settings.schema.until { it?.field("units.h12")?.value == value }
        }
        // One installs, both see it, and both are told how it went
        val file = folder.root.toPath().resolve("small_1.0_all.ipk")
        Files.write(file, programs.run(exec + listOf("cat", "/var/tmp/ipk/small_1.0_all.ipk"), ByteArray(0), emptyMap()).output)
        ui { one.pickPackage(file) }
        one.packages.state.until { it is PackageState.Confirm }
        ui { one.packages.install() }
        val finished = one.packages.state.until { it is PackageState.Finished || it is PackageState.Failed }
        assertTrue("$finished", (finished as? PackageState.Finished)?.result?.ok == true)
        two.packages.packages.until { all -> all?.any { it.name == "small" } == true }
        // The result of another computer is nothing this one is waiting for, but it is told
        ui {
            one.packages.dismiss()
            two.packages.dismiss()
            two.packages.remove("small")
        }
        one.packages.packages.until { all -> all != null && all.none { it.name == "small" } }
    }

    /** Nothing comes through for a while, as with a watch that sleeps: nothing is lost */
    @Test
    fun sleep() = live {
        val watch = watch(paired("me"))
        on(watch)
        watch.settings.schema.until { it != null }
        network!!.held = true
        ui { watch.settings.set("units.h12", true) }
        delay(12_000)
        assertEquals(Connection.On, watch.state.value)
        network!!.held = false
        val other = watch(paired("other"), "other")
        on(other)
        other.settings.schema.until { it?.field("units.h12")?.value == true }
        assertEquals(Connection.On, watch.state.value)
        // Asleep when it begins
        ui { watch.stop() }
        network!!.held = true
        ui { watch.connect() }
        delay(8_000)
        assertTrue(watch.state.value is Connection.Connecting)
        network!!.held = false
        watch.state.until { it == Connection.On }
    }

    /** It breaks in the middle of a file, and goes on from there by itself */
    @Test
    fun cutInAFile() = live {
        val watch = watch(paired("me"))
        on(watch)
        watch.packages.packages.until { it != null }
        val file = folder.root.toPath().resolve("large_1.0_all.ipk")
        Files.write(file, programs.run(exec + listOf("cat", "/var/tmp/ipk/large_1.0_all.ipk"), ByteArray(0), emptyMap()).output)
        assertTrue(Files.size(file) > 5_000_000)
        ui { watch.pickPackage(file) }
        watch.packages.state.until { it is PackageState.Confirm }
        network!!.cutAfter = 2_000_000
        val states = mutableListOf<Connection>()
        val seen = scope.launch { watch.state.collect { states += it } }
        ui { watch.packages.install() }
        val finished = watch.packages.state.until(120) { it is PackageState.Finished || it is PackageState.Failed }
        seen.cancel()
        assertTrue("$finished", (finished as? PackageState.Finished)?.result?.ok == true)
        assertTrue("$states", states.any { it is Connection.Connecting })
    }

    @Test
    fun wallpaper() = live {
        val watch = watch(paired("me"))
        on(watch)
        watch.settings.schema.until { it != null }
        val file = folder.newFile("picture.png")
        ImageIO.write(BufferedImage(900, 700, BufferedImage.TYPE_INT_RGB), "png", file)
        ui { watch.pickPicture(file.toPath()) }
        val picture = watch.picture.until { it != null }!!
        ui { watch.sendWallpaper(Crop.middle(picture.width, picture.height)) }
        watch.wallpapers.state.until { it is Wallpapers.State.Sending }
        val state = watch.wallpapers.state.until { it !is Wallpapers.State.Sending }
        val saved = on("ls /home/ceres/.local/share/asteroid-launcher/wallpapers/full || true")
        assertTrue("$saved $state", "phone-" in saved)
    }

    @Test
    fun anotherHostKey() = live {
        val watch = watch(paired("me"))
        on(watch)
        ui { watch.stop() }
        on("mkdir -p /root/kept && cp -p /etc/ssh/ssh_host_ed25519_key* /root/kept/ && rm /etc/ssh/ssh_host_ed25519_key* && ssh-keygen -qA && pkill -o -x sshd; /usr/sbin/sshd -p 2222")
        try {
            assertEquals(Trouble.HOST_KEY, off(watch))
        } finally {
            on("cp -p /root/kept/* /etc/ssh/ && pkill -o -x sshd; /usr/sbin/sshd -p 2222")
        }
        on(watch)
    }

    @Test
    fun servicesGone() = live {
        val watch = watch(paired("me"))
        on(watch)
        on("sh /usr/libexec/watch-bridge-setup stop")
        try {
            assertEquals(Trouble.NO_SERVICES, watch.state.until { it is Connection.Off }.let { (it as Connection.Off).trouble })
            on("mv /usr/libexec/watch-bridge /root/watch-bridge")
            try {
                val trouble = off(watch)
                assertTrue("$trouble", trouble == Trouble.KEY_REFUSED || trouble == Trouble.OTHER_SYSTEM)
            } finally {
                on("mv /root/watch-bridge /usr/libexec/watch-bridge")
            }
            on("touch /root/nothing; pkill -x sshd || true")
            assertEquals(Trouble.OTHER_SYSTEM, off(watch))
        } finally {
            on("sh /usr/libexec/watch-bridge-setup start; pgrep -x sshd >/dev/null || /usr/sbin/sshd -p 2222")
        }
        on(watch)
        assertFalse(watch.services.value.isEmpty())
    }
}
