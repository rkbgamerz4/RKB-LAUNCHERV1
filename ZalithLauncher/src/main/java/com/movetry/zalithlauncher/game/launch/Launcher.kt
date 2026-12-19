package com.movetry.zalithlauncher.game.launch

import android.content.Context
import android.os.Build
import android.os.LocaleList
import android.system.Os
import android.util.ArrayMap
import androidx.annotation.CallSuper
import androidx.compose.ui.unit.IntSize
import com.movetry.zalithlauncher.BuildKeys
import com.movetry.zalithlauncher.game.perf.parseHeapMiB
import com.movetry.zalithlauncher.game.perf.parseHeapMiB
import com.movetry.zalithlauncher.bridge.LoggerBridge
import com.movetry.zalithlauncher.bridge.ZLBridge
import com.movetry.zalithlauncher.bridge.ZLNativeInvoker
import com.movetry.zalithlauncher.components.Components
import com.movetry.zalithlauncher.components.UnpackComponentsTask
import com.movetry.zalithlauncher.context.GlobalContext
import com.movetry.zalithlauncher.game.multirt.Runtime
import com.movetry.zalithlauncher.game.multirt.RuntimesManager
import com.movetry.zalithlauncher.game.path.getGameHome
import com.movetry.zalithlauncher.game.plugin.ffmpeg.FFmpegPluginManager
import com.movetry.zalithlauncher.game.plugin.natives.NativePluginManager
import com.movetry.zalithlauncher.game.plugin.renderer.RendererPluginManager
import com.movetry.zalithlauncher.game.perf.parseHeapMiB
import com.movetry.zalithlauncher.path.LibPath
import com.movetry.zalithlauncher.path.PathManager
import com.movetry.zalithlauncher.setting.AllSettings
import com.movetry.zalithlauncher.setting.unit.getOrMin
import com.movetry.zalithlauncher.utils.device.Architecture
import com.movetry.zalithlauncher.utils.device.Architecture.ARCH_X86
import com.movetry.zalithlauncher.utils.device.Architecture.is64BitsDevice
import com.movetry.zalithlauncher.utils.logging.Logger
import com.movetry.zalithlauncher.utils.network.getSystemDnsServerAddresses
import com.movetry.zalithlauncher.utils.string.getMessageOrToString
import com.movetry.zalithlauncher.utils.string.splitPreservingQuotes
import com.oracle.dalvik.VMLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.io.FileUtils
import java.io.File
import java.io.IOException
import java.util.Locale
import android.widget.Toast

private const val TAG = "Launcher"

abstract class Launcher(
    val onExit: (code: Int, isSignal: Boolean) -> Unit,
    val openPath: (folder: File) -> Unit
) {
    lateinit var runtime: Runtime
        protected set

    /**
     * 当前启动版本的 LWJGL natives 目录
     */
    lateinit var lwjglNativesDir: String
        private set

    /** 当前启动版本要求的 LWJGL 版本（见 [detectLwjglVersion]），0 = 未探测/默认 */
    protected var lwjglVersion: Int = 0
        private set

    /**
     * 初始化 LWJGL 组件
     */
    protected suspend fun initLwjglComponent(context: Context, version: Int) {
        check(!::lwjglNativesDir.isInitialized) { "LWJGL component has already been initialized" }
        lwjglVersion = version
        lwjglNativesDir = File(
            PathManager.DIR_COMPONENTS,
            "lwjgl/${lwjglVersionDir(version)}/natives/${Architecture.archAsStringAndroid(Architecture.getDeviceArchitecture())}"
        ).absolutePath
        verifyLwjglNatives(context)
    }

    private suspend fun verifyLwjglNatives(context: Context) {
        val versionDir = lwjglVersionDir(lwjglVersion)
        val coreLib = File(lwjglNativesDir, "liblwjgl.so")

        if (coreLib.isFile) {
            LoggerBridge.appendInfo("LWJGL: LWJGL $versionDir natives check passed: path=$lwjglNativesDir (liblwjgl.so found)")
            return
        }

        LoggerBridge.appendInfo("LWJGL: LWJGL natives check failed: liblwjgl.so not found in $lwjglNativesDir, re-unpacking the LWJGL component now")

        withContext(Dispatchers.IO) {
            runCatching {
                val component = Components.entries.firstOrNull {
                    it.component == "lwjgl/$versionDir"
                } ?: error("Unrecognized LWJGL component: lwjgl/$versionDir")
                UnpackComponentsTask(context, component).run()
            }.onFailure { e ->
                LoggerBridge.appendInfo("LWJGL: Failed to re-unpack the LWJGL component: ${e.getMessageOrToString()}")
            }
        }

        if (coreLib.isFile) {
            LoggerBridge.appendInfo("LWJGL: LWJGL $versionDir natives check passed after re-unpack: path=$lwjglNativesDir (liblwjgl.so found)")
        } else {
            LoggerBridge.appendInfo("LWJGL: LWJGL natives are still missing after re-unpack: liblwjgl.so not found in $lwjglNativesDir, the game may fail to launch")
        }
    }

    private val runtimeHome: String by lazy {
        RuntimesManager.getRuntimeHome(runtime.name).absolutePath
    }

    private fun getJavaHome() = if (runtime.isJDK8) "$runtimeHome/jre" else runtimeHome

    abstract suspend fun launch(screenSize: IntSize): Int
    abstract fun chdir(): String
    abstract fun getLogFile(): File
    abstract fun exit()

    /**
     * 游戏目录（.minecraft），默认为当前选择的游戏目录
     */
    protected open fun getMinecraftPath(): String = getGameHome()

    protected suspend fun launchJvm(
        context: Context,
        jvmArgs: List<String>,
        userHome: String,
        userArgs: String,
        screenSize: IntSize,
        useLocalLanguage: Boolean = true
    ): Int {
        RkbLaunchTrace.mark("jvm_environment_start")
        ZLNativeInvoker.staticLauncher = this

        ZLBridge.setLdLibraryPath(getRuntimeLibraryPath())

        LoggerBridge.appendTitle("Env Map")
        setEnv(screenSize)
        RkbLaunchTrace.mark("jvm_environment_ready")

        LoggerBridge.appendTitle("DLOPEN Java Runtime")
        RkbLaunchTrace.mark("native_library_load_start")
        dlopenJavaRuntime()

        dlopenEngine()
        RkbLaunchTrace.mark("native_library_load_done")

        return launchJavaVM(
            context = context,
            jvmArgs = jvmArgs,
            userHome = userHome,
            userArgs = userArgs,
            screenSize = screenSize,
            useLocalLanguage = useLocalLanguage
        )
    }

    //伪 suspend 函数，等待 JVM 的退出代码
    private suspend fun launchJavaVM(
        context: Context,
        jvmArgs: List<String>,
        userHome: String,
        userArgs: String,
        screenSize: IntSize,
        useLocalLanguage: Boolean
    ): Int {
        val args = getJavaArgs(
            userHome = userHome,
            userArgumentsString = userArgs,
            screenSize = screenSize,
            useLocalLanguage = useLocalLanguage
        ).toMutableList()

        val uiRam = progressFinalUserArgs(args)
        // Abort if effective RAM below project minimum 512 MiB heap policy
        if (uiRam < 512) {
            Toast.makeText(context, "Effective RAM ${uiRam} MiB is below the minimum 512 MiB required to launch Minecraft.", Toast.LENGTH_LONG).show()
            Logger.error(TAG, "Effective RAM ${uiRam} MiB is below the minimum 512 MiB required to launch Minecraft.")
            return -1
        }

        args.addAll(jvmArgs)

        // Normalize heap arguments: ensure UI-configured RAM is authoritative,
        // remove conflicting/duplicate heap flags, and guarantee exactly one
        // valid "-Xmx" and one valid "-Xms" remain with Xms <= Xmx.
        normalizeHeapArguments(args, uiRam)

        args.add(0, "$runtimeHome/bin/java")
        RkbLaunchTrace.mark("java_arguments_ready")

        LoggerBridge.appendTitle("JVM Args")
        val iterator = args.iterator()
        while (iterator.hasNext()) {
            val arg = iterator.next()
            if (arg.startsWith("--accessToken") && iterator.hasNext()) {
                iterator.next()
                LoggerBridge.appendInfo(arg)
                LoggerBridge.appendInfo("********************")
                continue
            }
            LoggerBridge.appendInfo(arg)
        }

        ZLBridge.setupExitMethod(context.applicationContext)
        ZLBridge.initializeGameExitHook()
        ZLBridge.chdir(chdir())

        RkbLaunchTrace.mark("embedded_jvm_call")
        val exitCode = VMLauncher.launchJVM(args.toTypedArray())
        RkbLaunchTrace.mark("embedded_jvm_returned")
        LoggerBridge.append("Java Exit code: $exitCode")
        return exitCode
    }

    /**
     * 添加 JVM 参数
     */
    protected open fun MutableMap<String, String>.putJavaArgs() {}

    /**
     * Normalizes the JVM heap argument list after all arguments have been appended.
     * Removes all conflicting -Xmx/-Xms/-XX:MaxHeapSize/-XX:InitialHeapSize flags,
     * and inserts exactly one valid "-Xmx" and one valid "-Xms" based on the
     * UI-configured heap allocation. The UI-configured heap is the authoritative
     * maximum; instance arguments are not allowed to increase it.
     * Preserves all unrelated JVM arguments and their original ordering.
     *
     * @param args the full JVM argument list to normalize (modified in place)
     * @param uiHeap the UI-configured heap size in MiB (the authoritative maximum)
     */
    private fun normalizeHeapArguments(args: MutableList<String>, uiHeap: Int) {
        // Remove ALL heap-related arguments to start fresh
        args.removeAll { it.startsWith("-Xmx") }
        args.removeAll { it.startsWith("-XX:MaxHeapSize=") }
        args.removeAll { it.startsWith("-Xms") }
        args.removeAll { it.startsWith("-XX:InitialHeapSize=") }

        // Find the instance -Xmx if present (never increase above uiHeap)
        val instanceXmx = args.find { it.startsWith("-Xmx") || it.startsWith("-XX:MaxHeapSize=") }
        val instanceXmxMiB = instanceXmx?.let { parseHeapMiB(it) }

        // Add exactly one "-Xmx" with the UI-configured heap size (authoritative maximum)
        // The UI-configured heap is the authoritative maximum; instance arguments
        // are not allowed to increase it.
        if (uiHeap >= 512) {
            args.add("-Xmx${uiHeap}M")
        } else {
            // uiHeap < 512: this branch is unreachable due to the abort check in launchJavaVM(),
            // but preserved for completeness. Sets 512 MiB as both Xmx and Xms minimum.
            args.add("-Xmx512M")
        }

        // Add exactly one "-Xms" that does not exceed the maximum heap.
        // For LowEnd profile: Xms = half of final Xmx, minimum 512 MiB, never above Xmx.
        // For other profiles: keep original behavior.
        val initialHeap = when {
            instanceXmxMiB != null -> instanceXmxMiB  // preserve user's -Xmx as -xms base
            uiHeap >= 512 -> uiHeap
            else -> 512
        }
        // LowEnd rule: Xms must not exceed Xmx, and must be at least 512 MiB.
        // Since uiHeap is the authoritative maximum and instance Xmx cannot exceed it,
        // initialHeap is already <= uiHeap. Enforce minimum 512 MiB.
val finalXms = when {
            instanceXmxMiB != null -> uiHeap.coerceAtMost(maxOf(512, uiHeap / 2))
            other -> initialHeap.coerceIn(512, Int.MAX_VALUE).coerceAtMost(uiHeap)
        }        if (finalXms >= 512) {
            args.add("-Xms${finalXms}M")
        }
    }

    private fun getJavaArgs(
        userHome: String,
        userArgumentsString: String,
        screenSize: IntSize,
        useLocalLanguage: Boolean
    ): List<String> {
        val userArguments = userArgumentsString.splitPreservingQuotes().toMutableList()
        val resolvFile = ensureDNSConfig()

        val overridableArguments = mutableMapOf<String, String>().apply {
            put("java.home", getJavaHome())
            put("java.io.tmpdir", PathManager.DIR_CACHE.absolutePath)
            put("jna.boot.library.path", PathManager.DIR_NATIVE_LIB)
            put("user.home", userHome)
            if (useLocalLanguage) {
                put("user.language", System.getProperty("user.language") ?: "en")
                put("user.country", Locale.getDefault().country)
                put("user.timezone", TimeZone.getDefault().id)
                put("os.name", "Linux")
                put("os.version", "Android-${Build.VERSION.RELEASE}")
                put("pojav.path.minecraft", getMinecraftPath())
                put("pojav.path.private.account", PathManager.DIR_DATA_BASES.absolutePath)
                put("org.lwjgl.vulkan.libname", "libvulkan.so")
                // LWJGL 3.4 的 Library.loadSystem 通过该属性定位 native 库。
                // 指向 per-version natives 目录，保证 3.4.x 游戏加载对应版本的 liblwjgl.so 等。
                put("org.lwjgl.librarypath", lwjglNativesDir)
                put("glfwstub.windowWidth", screenSize.width.toString())
                put("glfwstub.windowHeight", screenSize.height.toString())
                put("glfwstub.initEgl", "false")
                put("ext.net.resolvPath", resolvFile.absolutePath)

                put("log4j2.formatMsgNoLookups", "true")
                // Fix RCE vulnerability of log4j2
                put("java.rmi.server.useCodebaseOnly", "true")
                put("com.sun.jndi.rmi.object.trustURLCodebase", "false")
                put("com.sun.jndi.cosnaming.object.trustURLCodebase", "false")

                put("net.minecraft.clientmodname", BuildKeys.LAUNCHER_NAME)

                // fml
                put("fml.earlyprogresswindow", "false")
                put("fml.ignoreInvalidMinecraftCertificates", "true")
                put("fml.ignorePatchDiscrepancies", "true")

                put("loader.disable_forked_guis", "true")
                put("jdk.lang.Process.launchMechanism", "FORK")

                put("sodium.checks.issue2561", "false")

                put("file.encoding", "UTF-8")
                put("sun.stdout.encoding", "UTF-8")
                put("sun.stderr.encoding", "UTF-8")

                put("cpu.name", getSocName())

                putJavaArgs()
        }.map { entry ->
            "-D${entry.key}=${entry.value}"
        }

        val additionalArguments = overridableArguments.filter { arg ->
            val stripped = arg.substringBefore('=')
            val overridden = userArguments.any { it.startsWith(stripped) }
            if (overridden) {
                Logger.info(TAG, "Arg skipped: $arg")
            }
            !overridden
        }

        userArguments += additionalArguments
        return userArguments
    }

    /**
     * 确保 DNS 配置文件存在
     */
    private fun ensureDNSConfig(): File {
        val resolvFile = File(PathManager.DIR_GAME, "resolv.conf")
        val servers = buildResolvConfSet()
        Logger.info(TAG, "Using DNS servers for game: $servers")
        val configText = servers.joinToString(separator = "\n") { "nameserver $it" }
        runCatching {
            // 配置文件不存在或内容不一致时覆写一次
            if (!resolvFile.exists() || resolvFile.readText().trim() != configText.trim()) {
                resolvFile.writeText(configText)
            }
        }.onFailure {
            Logger.warning(TAG, "Failed to create resolv.conf", it)
            FileUtils.deleteQuietly(resolvFile)
        }
        return resolvFile
    }

    private fun buildResolvConfSet(): Set<String> {
        return buildSet {
            getSystemDnsServerAddresses()
                // JNDI DNS 的 nameserver 解析无法处理裸 IPv6 地址，仅保留 IPv4
                ?.filterNot { it.contains(':') }
                ?.let { addAll(it) }

            // 按地区获取公共 DNS
            if (LocaleList.getDefault().get(0).displayName != Locale.CHINA.displayName) {
                add("1.1.1.1")
                add("1.0.0.1")
            } else {
                add("223.5.5.5")
                add("119.29.29.29")
            }
        }
    }

    /**
     * @param args 需要进行处理的参数
     * @param ramAllocation 指定内存空间大小
     */
    protected open fun progressFinalUserArgs(
        args: MutableList<String>,
        ramAllocation: Int = AllSettings.ramAllocation.getOrMin()
    ): Int {
        args.purgeArg("-Xms")
        args.purgeArg("-Xmx")
        args.purgeArg("-d32")
        args.purgeArg("-d64")
        args.purgeArg("-Xint")
        args.purgeArg("-XX:+UseTransparentHugePages")
        args.purgeArg("-XX:+UseLargePagesInMetaspace")
        args.purgeArg("-XX:+UseLargePages")
        args.purgeArg("-Dorg.lwjgl.opengl.libname")
        // Don't let the user specify a custom Freetype library (as the user is unlikely to specify a version compiled for Android)
        args.purgeArg("-Dorg.lwjgl.freetype.libname")
        // Overridden by us to specify the exact number of cores that the android system has
        args.purgeArg("-XX:ActiveProcessorCount")

        //Add automatically generated args
        val ramAllocationString = ramAllocation.toString()
        args.add("-Xms${ramAllocationString}M")
        args.add("-Xmx${ramAllocationString}M")

        args.add("-Dorg.lwjgl.openal.libname=${PathManager.DIR_NATIVE_LIB}/libopenal.so")

        // Force LWJGL to use the Freetype library intended for it, instead of using the one
        // that we ship with Java (since it may be older than what's needed).
        // 始终指向 LWJGL 组件 natives 目录内的库，禁止回退到应用原生 libs 目录（其中不含 LWJGL 系库）
        args.add("-Dorg.lwjgl.freetype.libname=${File(lwjglNativesDir, "libfreetype.so").absolutePath}")

        // Our spirv-cross is compiled shared, so it gets named shared.
        args.add("-Dorg.lwjgl.spvc.libname=spirv-cross-c-shared")

        // We don't have jemalloc for our LWJGL so set the allocator to system to avoid error logs
        args.add("-Dorg.lwjgl.system.allocator=system")

        // Some phones are not using the right number of cores, fix that
        args.add("-XX:ActiveProcessorCount=${java.lang.Runtime.getRuntime().availableProcessors()}")

        return ramAllocation
    }

    protected fun MutableList<String>.purgeArg(argStart: String) {
        removeIf { arg: String -> arg.startsWith(argStart) }
    }

    protected fun getJavaLibDir(): String {
        val architecture = runtime.arch?.let { arch ->
            if (Architecture.archAsInt(arch) == ARCH_X86) "i386/i486/i586"
            else arch
        } ?: throw IOException("Unsupported runtime environment: ${runtime.name}, arch is null!")

        var libDir = "/lib"
        architecture.split("/").forEach { arch ->
            val file = File(runtimeHome, "lib/$arch")
            if (file.exists() && file.isDirectory()) {
                libDir = "/lib/$arch"
            }
        }
        return libDir
    }

    /** True when the runtime ships the "server" JVM (needed for the G1/Serial options of the RKB profiles). */
    protected fun isServerVm(): Boolean = getJvmLibDir() == "/server"

    private fun getJvmLibDir(): String {
        val jvmLibDir: String
        val path = (if (RuntimesManager.isJDK8(runtimeHome)) "/jre" else "") + getJavaLibDir()
        val jvmFile = File("$runtimeHome$path/server/libjvm.so")
        jvmLibDir = if (jvmFile.exists()) "/server" else "/client"
        return jvmLibDir
    }

    protected fun getRuntimeLibraryPath(): String {
        val javaLibDir = getJavaLibDir()
        val jvmLibDir = getJvmLibDir()

        val libName = if (is64BitsDevice) "lib64" else "lib"
        val paths = buildList {
            FFmpegPluginManager.takeIf { it.isAvailable }?.libraryPath?.let { add(it) }
            RendererPluginManager.selectedRendererPlugin?.path?.let { add(it) }
            addAll(NativePluginManager.getPaths())
            add("$runtimeHome$javaLibDir/jli")
            if (runtime.isJDK8) {
                add("$runtimeHome/jre$javaLibDir$jvmLibDir:$runtimeHome/jre$javaLibDir")
            } else {
                add("$runtimeHome$javaLibDir$jvmLibDir")
            }
            add("/system/$libName")
            add("/vendor/$libName")
            add("/vendor/$libName/hw")
            add("/system_ext/$libName")
            add(LibPath.JNA.absolutePath)
            PathManager.DIR_RUNTIME_MOD?.absolutePath?.let { add(it) }
            add(lwjglNativesDir)
            add(PathManager.DIR_NATIVE_LIB)
        }
        return paths.joinToString(":")
    }

    protected fun getLibraryPath(): String {
        val libDirName = if (is64BitsDevice) "lib64" else "lib"
        val path = listOfNotNull(
            // per-version LWJGL natives 优先，避免 APK 内旧版 native 抢占
            lwjglNativesDir,
            "/system/$libDirName",
            "/vendor/$libDirName",
            "/vendor/$libDirName/hw",
            "/system_ext/$libDirName",
            RendererPluginManager.selectedRendererPlugin?.path,
            PathManager.DIR_RUNTIME_MOD?.absolutePath,
            PathManager.DIR_NATIVE_LIB
        )
        return path.joinToString(":")
    }

    protected fun findInLdLibPath(libName: String): String {
        val path = getLibraryPath()
        return path.split(":").find { libPath ->
            val file = File(libPath, libName)
            file.exists() && file.isFile
        }?.let {
            File(it, libName).absolutePath
        } ?: libName
    }

    private fun locateLibs(path: File): List<File> {
        val children = path.listFiles() ?: return emptyList()
        return children.flatMap { file ->
            when {
                file.isFile && file.name.endsWith(".so") -> listOf(file)
                file.isDirectory -> locateLibs(file)
                else -> emptyList()
            }
        }
    }

    private fun setEnv(screenSize: IntSize) {
        val envMap = runCatching {
            initEnv(screenSize)
        }.onFailure {
            LoggerBridge.appendTitle("Init Env Failed")
            LoggerBridge.append(it.stackTraceToString())
        }.getOrThrow()
        envMap.forEach { (key, value) ->
            LoggerBridge.appendInfo("$key = $value")
            runCatching {
                Os.setenv(key, value, true)
            }.onFailure {
                Logger.error(TAG, "Unable to set environment variable.", it)
            }
        }
    }

    @CallSuper
    protected open fun initEnv(screenSize: IntSize): MutableMap<String, String> {
        val envMap: MutableMap<String, String> = ArrayMap()
        setJavaEnv(
            screenSize = screenSize,
            envMap = { envMap }
        )
        return envMap
    }

    private fun setJavaEnv(
        screenSize: IntSize,
        envMap: () -> MutableMap<String, String>
    ) {
        val path = listOfNotNull("$runtimeHome/bin", Os.getenv("PATH"))

        envMap().let { map ->
            map["POJAV_NATIVEDIR"] = PathManager.DIR_NATIVE_LIB
            map["JAVA_HOME"] = getJavaHome()
            map["HOME"] = PathManager.DIR_FILES_EXTERNAL.absolutePath
            map["TMPDIR"] = PathManager.DIR_CACHE.absolutePath
            map["LD_LIBRARY_PATH"] = getLibraryPath()
            map["PATH"] = path.joinToString(":")
            map["AWTSTUB_WIDTH"] = screenSize.width.toString()
            map["AWTSTUB_HEIGHT"] = screenSize.height.toString()
            map["MOD_ANDROID_RUNTIME"] = PathManager.DIR_RUNTIME_MOD?.absolutePath ?: ""
            map["DALVIK_JAVAVM"] = ZLBridge.getJavaVMPointer().toString()
            map["DALVIK_APPLICATION"] = ZLBridge.jObjectToString(GlobalContext.applicationContext)
            map["ALSOFT_DRIVERS"] = "opensl"

            if (AllSettings.dumpShaders.getValue()) map["LIBGL_VGPU_DUMP"] = "1"
            if (AllSettings.zinkPreferSystemDriver.getValue()) map["POJAV_ZINK_PREFER_SYSTEM_DRIVER"] = "1"
            if (AllSettings.vsyncInZink.getValue()) map["POJAV_VSYNC_IN_ZINK"] = "1"

            if (FFmpegPluginManager.isAvailable) map["POJAV_FFMPEG_PATH"] = FFmpegPluginManager.executablePath!!
        }
    }

    private fun dlopenJavaRuntime() {
        var javaLibDir = "$runtimeHome${getJavaLibDir()}"
        val jliLibDir = if (File("$javaLibDir/jli/libjli.so").exists()) "$javaLibDir/jli" else javaLibDir

        if (runtime.isJDK8) {
            javaLibDir = "$runtimeHome/jre${getJavaLibDir()}"
        }
        val jvmLibDir = "$javaLibDir${getJvmLibDir()}"
        ZLBridge.dlopen("$jliLibDir/libjli.so")
        ZLBridge.dlopen("$jvmLibDir/libjvm.so")
        ZLBridge.dlopen("$javaLibDir/libfreetype.so")
        ZLBridge.dlopen("$javaLibDir/libverify.so")
        ZLBridge.dlopen("$javaLibDir/libjava.so")
        ZLBridge.dlopen("$javaLibDir/libnet.so")
        ZLBridge.dlopen("$javaLibDir/libnio.so")
        ZLBridge.dlopen("$javaLibDir/libawt.so")
        ZLBridge.dlopen("$javaLibDir/libawt_headless.so")
        ZLBridge.dlopen("$javaLibDir/libfontmanager.so")
        locateLibs(File(runtimeHome)).forEach { file ->
            ZLBridge.dlopen(file.absolutePath)
        }
    }

    @CallSuper
    protected open fun dlopenEngine() {
        ZLBridge.dlopen("${PathManager.DIR_NATIVE_LIB}/libopenal.so")
    }
}

fun getCacioJavaArgs(
    screenSize: IntSize,
    isJava8: Boolean
): List<String> {
    val argsList: MutableList<String> = ArrayList()

    // Caciocavallo config AWT-enabled version
    argsList.add("-Djava.awt.headless=false")
    argsList.add("-Dcacio.managed.screensize=${screenSize.width}x${screenSize.height}")
    argsList.add("-Dcacio.font.fontmanager=sun.awt.X11FontManager")
    argsList.add("-Dcacio.font.fontscaler=sun.font.FreetypeFontScaler")
    argsList.add("-Dswing.defaultlaf=javax.swing.plaf.nimbus.NimbusLookAndFeel")
    if (isJava8) {
        argsList.add("-Dawt.toolkit=net.java.openjdk.cacio.ctc.CTCToolkit")
        argsList.add("-Djava.awt.graphicsenv=net.java.openjdk.cacio.ctc.CTCGraphicsEnvironment")
    } else {
        argsList.add("-Dawt.toolkit=com.github.caciocavallosilano.cacio.ctc.CTCToolkit")
        argsList.add("-Djava.awt.graphicsenv=com.github.caciocavallosilano.cacio.ctc.CTCGraphicsEnvironment")
        argsList.add("-javaagent:${LibPath.CACIO_17_AGENT.absolutePath}")

        argsList.add("--add-exports=java.desktop/java.awt=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/java.awt.peer=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/sun.awt.image=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/sun.java2d=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/java.awt.dnd.peer=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/sun.awt=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/sun.awt.event=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/sun.awt.datatransfer=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/sun.font=ALL-UNNAMED")
        argsList.add("--add-exports=java.base/sun.security.action=ALL-UNNAMED")
        argsList.add("--add-opens=java.base/java.util=ALL-UNNAMED")
        argsList.add("--add-opens=java.desktop/java.awt=ALL-UNNAMED")
        argsList.add("--add-opens=java.desktop/sun.font=ALL-UNNAMED")
        argsList.add("--add-opens=java.desktop/sun.java2d=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/sun.awt.datatransfer=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/sun.awt.event=ALL-UNNAMED")
        argsList.add("--add-exports=java.desktop/sun.font=ALL-UNNAMED")
        argsList.add("--add-opens=java.base/java.lang.reflect=ALL-UNNAMED")

        // Opens the java.net package to Arc DNS injector on Java 9+
        argsList.add("--add-opens=java.base/java.net=ALL-UNNAMED")
    }

    val cacioClassPath = StringBuilder()
    cacioClassPath.append("-Xbootclasspath/").append(if (isJava8) "p" else "a")
    val cacioFiles = if (isJava8) LibPath.CACIO_8 else LibPath.CACIO_17
    cacioFiles.listFiles()?.onEach {
        if (it.name.endsWith(".jar")) cacioClassPath.append(":").append(it.absolutePath)
    }

    argsList.add(cacioClassPath.toString())

    return argsList

/**
 * 获取设备 SoC 名称，在 API 31+ 读取系统属性 ro.soc.model，若失败则返回 Build.HARDWARE
 */
fun getSocName(): String {
    return runCatching {
        ProcessBuilder("getprop", "ro.soc.model")
            .start()
            .inputStream
            .bufferedReader()
            .use { reader ->
                reader.readLine()
            }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.HARDWARE
}