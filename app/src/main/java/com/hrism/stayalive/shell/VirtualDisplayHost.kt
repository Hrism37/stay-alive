package com.hrism.stayalive.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcel
import android.os.PowerManager
import android.view.Surface
import androidx.annotation.Keep
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit

/**
 * 运行在 Shizuku UserService（shell uid）里的隐藏 VirtualDisplay 控制器。
 *
 * 这是实验功能：
 * - 每个目标包单独一个虚拟屏，避免多个应用挤在同一个虚拟屏上只有一个处于 resumed；
 * - 使用隐藏 IDisplayManager，而不是 DisplayManager.createVirtualDisplay，
 *   因为后者会按调用包做权限校验；这里显式使用 com.android.shell；
 * - 创建失败或启动失败由上层回退到普通 am start，不能让实验功能破坏基本保活；
 * - 隐藏 API 在 Android 14+ 才有 VirtualDisplayConfig；低版本会失败并走回退。
 *
 * 该路径没有在真机上验证过，成功只代表 binder 调用返回了合法 displayId / am 退出码。
 */
@Keep
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class VirtualDisplayHost(private val context: Context?) {

    private data class Slot(
        val packageName: String,
        val displayId: Int,
        val flags: Int,
        val imageReader: ImageReader,
        val thread: HandlerThread,
        val displayManager: Any,
        val callbackInterface: Class<*>,
        val callback: Any,
        var wakeLock: PowerManager.WakeLock?,
    )

    private val lock = Any()
    private val slots = LinkedHashMap<String, Slot>()

    fun createVirtualDisplay(
        packageName: String,
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
    ): Bundle {
        if (packageName.isBlank()) return errorBundle("包名为空")
        val safeWidth = width.coerceIn(64, 4096)
        val safeHeight = height.coerceIn(64, 4096)
        val safeDpi = dpi.coerceIn(120, 640)

        synchronized(lock) {
            val existing = slots[packageName]
            if (existing != null) return okBundle(existing.displayId)
            if (slots.size >= MAX_DISPLAYS) {
                return errorBundle("已达到实验性虚拟屏数量上限（$MAX_DISPLAYS）")
            }
        }

        val reader: ImageReader
        val thread: HandlerThread
        try {
            reader = ImageReader.newInstance(
                safeWidth,
                safeHeight,
                PixelFormat.RGBA_8888,
                3,
            )
            thread = HandlerThread("StayAlive-vd-${packageName.hashCode()}")
            thread.start()
            reader.setOnImageAvailableListener({ imageReader ->
                runCatching {
                    imageReader.acquireLatestImage()?.close()
                }
            }, Handler(thread.looper))
        } catch (t: Throwable) {
            return errorBundle("创建虚拟屏帧缓冲失败: ${brief(t)}")
        }

        var callback: Any? = null
        var displayId = -1
        var selectedFlags = 0
        var displayManager: Any? = null
        var callbackInterface: Class<*>? = null

        try {
            val serviceManager = Class.forName("android.os.ServiceManager")
            val displayBinder = serviceManager
                .getMethod("getService", String::class.java)
                .invoke(null, "display") as? IBinder
                ?: throw IllegalStateException("display 服务不可用")
            val stubClass = Class.forName("android.hardware.display.IDisplayManager\$Stub")
            displayManager = stubClass
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, displayBinder)
                ?: throw IllegalStateException("无法取得 IDisplayManager")
            callbackInterface = Class.forName("android.hardware.display.IVirtualDisplayCallback")

            callback = createCallback(callbackInterface)
            val builderClass = Class.forName("android.hardware.display.VirtualDisplayConfig\$Builder")
            val constructor = builderClass.getConstructor(
                String::class.java,
                java.lang.Integer.TYPE,
                java.lang.Integer.TYPE,
                java.lang.Integer.TYPE,
            )
            val setFlags = builderClass.getMethod("setFlags", java.lang.Integer.TYPE)
            val setSurface = builderClass.getMethod("setSurface", Surface::class.java)
            val build = builderClass.getMethod("build")
            val createMethod = displayManager.javaClass.methods.firstOrNull {
                it.name == "createVirtualDisplay" && it.parameterTypes.size == 4
            } ?: throw IllegalStateException("当前系统没有 IDisplayManager.createVirtualDisplay(config, callback, projection, package)")

            var lastError: String? = null
            for (flags in flagCandidates()) {
                val config = try {
                    val builder = constructor.newInstance(name, safeWidth, safeHeight, safeDpi)
                    setFlags.invoke(builder, flags)
                    setSurface.invoke(builder, reader.surface)
                    build.invoke(builder)
                } catch (t: Throwable) {
                    lastError = brief(t)
                    break
                }
                try {
                    val created = createMethod.invoke(
                        displayManager,
                        config,
                        callback,
                        null,
                        VirtualDisplayProtocol.SHELL_PACKAGE,
                    ) as? Int
                    if (created != null && created > 0) {
                        displayId = created
                        selectedFlags = flags
                        break
                    }
                    lastError = "createVirtualDisplay 返回 $created"
                } catch (t: Throwable) {
                    lastError = brief(t)
                }
            }
            if (displayId <= 0) {
                closeReader(reader, thread)
                return errorBundle("创建虚拟屏失败: ${lastError ?: "未知错误"}")
            }
        } catch (t: Throwable) {
            runCatching { closeReader(reader, thread) }
            return errorBundle("创建虚拟屏失败: ${brief(t)}")
        }

        val slot = Slot(
            packageName = packageName,
            displayId = displayId,
            flags = selectedFlags,
            imageReader = reader,
            thread = thread,
            displayManager = displayManager!!,
            callbackInterface = callbackInterface!!,
            callback = callback!!,
            wakeLock = acquireDisplayWakeLock(displayId, selectedFlags),
        )
        synchronized(lock) {
            val existing = slots[packageName]
            if (existing != null) {
                releaseSlot(slot, callRelease = true)
                return okBundle(existing.displayId)
            }
            slots[packageName] = slot
        }
        return okBundle(displayId)
    }

    fun launchOnVirtualDisplay(
        packageName: String,
        displayId: Int,
        component: String,
        timeoutSeconds: Int,
    ): Bundle {
        val slot = synchronized(lock) {
            slots[packageName]?.takeIf { it.displayId == displayId }
        } ?: return errorBundle("找不到 $packageName 的虚拟屏（displayId=$displayId）")

        val seconds = timeoutSeconds.coerceIn(1, 30)
        val process = try {
            ProcessBuilder(
                "/system/bin/am",
                "start",
                "--display",
                slot.displayId.toString(),
                "--user",
                "0",
                "-n",
                component,
                "-f",
                "0x18000000",
            ).redirectErrorStream(false).start()
        } catch (t: Throwable) {
            return errorBundle("启动 am 失败: ${brief(t)}")
        }

        val stdout = StringBuilder()
        val stderr = StringBuilder()
        val outReader = Thread {
            runCatching {
                process.inputStream.bufferedReader(Charsets.UTF_8).use { stdout.append(it.readText()) }
            }
        }.apply { isDaemon = true; start() }
        val errReader = Thread {
            runCatching {
                process.errorStream.bufferedReader(Charsets.UTF_8).use { stderr.append(it.readText()) }
            }
        }.apply { isDaemon = true; start() }

        val finished = try {
            process.waitFor(seconds.toLong(), TimeUnit.SECONDS)
        } catch (t: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!finished) runCatching { process.destroyForcibly() }
        outReader.join(1500)
        errReader.join(1500)

        val bundle = Bundle()
        bundle.putBoolean(VirtualDisplayProtocol.KEY_OK, finished)
        bundle.putInt(
            VirtualDisplayProtocol.KEY_EXIT_CODE,
            if (finished) runCatching { process.exitValue() }.getOrDefault(-1) else -1,
        )
        bundle.putString(VirtualDisplayProtocol.KEY_STDOUT, stdout.toString())
        bundle.putString(VirtualDisplayProtocol.KEY_STDERR, stderr.toString())
        bundle.putBoolean(VirtualDisplayProtocol.KEY_TIMED_OUT, !finished)
        return bundle
    }

    fun releaseVirtualDisplay(packageName: String) {
        val slot = synchronized(lock) { slots.remove(packageName) } ?: return
        releaseSlot(slot, callRelease = true)
    }

    fun releaseAll() {
        val toRelease = synchronized(lock) {
            val values = slots.values.toList()
            slots.clear()
            values
        }
        toRelease.forEach { releaseSlot(it, callRelease = true) }
    }

    private fun createCallback(callbackInterface: Class<*>): Any {
        val callbackBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                return true
            }
        }
        return Proxy.newProxyInstance(
            callbackInterface.classLoader,
            arrayOf(callbackInterface),
            object : InvocationHandler {
                override fun invoke(proxy: Any?, method: Method, args: Array<out Any?>?): Any? {
                    return when (method.name) {
                        "asBinder" -> callbackBinder
                        "toString" -> "StayAliveVirtualDisplayCallback"
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.firstOrNull()
                        else -> defaultValue(method.returnType)
                    }
                }
            },
        )
    }

    private fun defaultValue(type: Class<*>): Any? = when (type) {
        java.lang.Boolean.TYPE -> false
        java.lang.Byte.TYPE -> 0.toByte()
        java.lang.Short.TYPE -> 0.toShort()
        java.lang.Integer.TYPE -> 0
        java.lang.Long.TYPE -> 0L
        java.lang.Float.TYPE -> 0f
        java.lang.Double.TYPE -> 0.0
        java.lang.Character.TYPE -> '\u0000'
        else -> null
    }

    @Suppress("DEPRECATION")
    private fun acquireDisplayWakeLock(displayId: Int, flags: Int): PowerManager.WakeLock? {
        // 只有独立 display group 才安全地给虚拟屏单独持锁，避免把主屏也保持在常亮。
        if (context == null || (flags and FLAG_OWN_DISPLAY_GROUP) == 0) return null
        return try {
            val pm = context.getSystemService(PowerManager::class.java) ?: return null
            val method = PowerManager::class.java.getMethod(
                "newWakeLock",
                java.lang.Integer.TYPE,
                String::class.java,
                java.lang.Integer.TYPE,
            )
            val wl = method.invoke(
                pm,
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK,
                "StayAlive:vd-$displayId",
                displayId,
            ) as? PowerManager.WakeLock ?: return null
            wl.setReferenceCounted(false)
            wl.acquire()
            wl
        } catch (t: Throwable) {
            null
        }
    }

    private fun releaseSlot(slot: Slot, callRelease: Boolean) {
        if (callRelease) {
            runCatching {
                val method = slot.displayManager.javaClass.methods.firstOrNull {
                    it.name == "releaseVirtualDisplay" &&
                        it.parameterTypes.size == 1 &&
                        it.parameterTypes[0] == slot.callbackInterface
                }
                method?.invoke(slot.displayManager, slot.callback)
            }
        }
        runCatching {
            if (slot.wakeLock?.isHeld == true) slot.wakeLock?.release()
        }
        closeReader(slot.imageReader, slot.thread)
    }

    private fun closeReader(reader: ImageReader, thread: HandlerThread) {
        runCatching { reader.setOnImageAvailableListener(null, null) }
        runCatching { reader.close() }
        runCatching { thread.quitSafely() }
    }

    private fun flagCandidates(): List<Int> {
        val base = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY
        val touchRotates = base or FLAG_TOUCH or FLAG_ROTATES
        val trusted = touchRotates or FLAG_TRUSTED
        val full = trusted or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED or
            FLAG_OWN_FOCUS or FLAG_STEAL_TOP_FOCUS_DISABLED
        return listOf(
            full,
            full and FLAG_ALWAYS_UNLOCKED.inv(),
            full and FLAG_ALWAYS_UNLOCKED.inv() and FLAG_OWN_DISPLAY_GROUP.inv(),
            trusted,
            touchRotates,
            base,
        ).distinct()
    }

    private fun okBundle(displayId: Int): Bundle = Bundle().apply {
        putBoolean(VirtualDisplayProtocol.KEY_OK, true)
        putInt(VirtualDisplayProtocol.KEY_DISPLAY_ID, displayId)
        putString(VirtualDisplayProtocol.KEY_MESSAGE, "")
    }

    private fun errorBundle(message: String): Bundle = Bundle().apply {
        putBoolean(VirtualDisplayProtocol.KEY_OK, false)
        putInt(VirtualDisplayProtocol.KEY_DISPLAY_ID, -1)
        putString(VirtualDisplayProtocol.KEY_MESSAGE, message)
    }

    private fun brief(t: Throwable): String {
        val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
        return "${cause.javaClass.simpleName}: ${cause.message ?: "无详细信息"}"
    }

    companion object {
        const val MAX_DISPLAYS = 4

        private const val FLAG_PUBLIC = 1 shl 1
        private const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
        private const val FLAG_TOUCH = 1 shl 6
        private const val FLAG_ROTATES = 1 shl 7
        private const val FLAG_TRUSTED = 1 shl 10
        private const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
        private const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
        private const val FLAG_OWN_FOCUS = 1 shl 14
        private const val FLAG_STEAL_TOP_FOCUS_DISABLED = 1 shl 16
    }
}
