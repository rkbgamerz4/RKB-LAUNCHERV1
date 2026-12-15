package com.movtery.zalithlauncher.game.perf

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties

class ArvexStore(root: File, instance: File) {
    private val path = instance.canonicalFile
    private val id = MessageDigest.getInstance("SHA-256").digest(path.path.toByteArray())
        .joinToString("") { "%02x".format(it) }
    private val folder = File(root, "arvex-optimizer/$id")
    private val state = File(folder, "settings")
    private val options = File(path, "options.txt")
    private val advice = File(folder, "recommendation")

    private fun File.atomic(text: String) {
        val temp = File.createTempFile("arvex", ".tmp", parentFile)
        try {
            temp.outputStream().use { stream ->
                stream.write(text.toByteArray())
                stream.fd.sync()
            }
            Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private fun encode(plan: ArvexPlan?) = plan?.run {
        listOf(tier.name, mode.name, jvm, memory, pacing, guard, graphics, excluded.sorted().joinToString("|")).joinToString(",")
    }.orEmpty()

    private fun decode(raw: String?): ArvexPlan? {
        if (raw.isNullOrEmpty()) return null
        val fields = raw.split(',')
        return ArvexPlan(RamTier.valueOf(fields[0]), PlayMode.valueOf(fields[1]),
            fields[2].toBooleanStrict(), fields[3].toBooleanStrict(), fields[4].toBooleanStrict(),
            fields[5].toBooleanStrict(), fields[6].toBooleanStrict(),
            fields.getOrNull(7)?.split('|')?.filter { it.isNotEmpty() }?.toSet()
                ?: if (fields[0] == RamTier.Light.name && fields[6] == "true")
                    setOf("entityShadows", "entityDistanceScaling", "biomeBlendRadius") else emptySet())
    }

    private fun read() = Properties().apply {
        if (state.exists()) state.reader().use { load(it) }
    }

    private fun write(data: Properties) {
        folder.mkdirs()
        val output = java.io.StringWriter()
        data.store(output, null)
        state.atomic(output.toString())
    }

    fun current() = decode(read().getProperty("active"))
    fun recommendation() = if (advice.isFile) advice.readText() else ""
    fun advise(message: String) = advice.atomic(message)

    fun apply(plan: ArvexPlan, isolated: Boolean) = change(plan, isolated, false)
    fun restore(isolated: Boolean) = change(null, isolated, true)

    private fun change(request: ArvexPlan?, isolated: Boolean, restore: Boolean) = synchronized(lock) {
        val old = read()
        val active = decode(old.getProperty("active"))
        val next = if (restore) decode(old.getProperty("previous")) else request
        val data = Properties()
        data.setProperty("active", encode(next))
        if (!restore) data.setProperty("previous", encode(active))
        val before = active?.options().orEmpty()
        val after = next?.options().orEmpty()
        val keys = before.keys + after.keys
        if (keys.isNotEmpty()) {
            require(isolated && options.canonicalFile == options && options.isFile) {
                "Use a version-isolated game directory and launch it once before changing graphics."
            }
            val original = options.readText()
            val lines = original.split('\n').toMutableList()
            for (key in keys) {
                val indices = lines.indices.filter { lines[it].startsWith("$key:") }
                require(indices.size <= 1) { "Duplicate option $key. No changes applied." }
                val index = indices.firstOrNull()
                val value = index?.let { lines[it].substringAfter(':').removeSuffix("\r") }
                val edited = if (restore) value != old.getProperty("written.$key")
                    else before.containsKey(key) && value != before[key]
                val baseline = if (before.containsKey(key) && !edited) old.getProperty("base.$key") else value
                if (key in after && baseline != null) data.setProperty("base.$key", baseline)
                val prior = if (restore) baseline else value
                if (prior != null) data.setProperty("prior.$key", prior)
                if (edited && (restore || key !in after)) {
                    if (value != null) data.setProperty("written.$key", value)
                    continue
                }
                val replacement = if (restore) old.getProperty("prior.$key") else after[key] ?: baseline
                if (replacement != null) data.setProperty("written.$key", replacement)
                when {
                    replacement == null && index != null -> lines.removeAt(index)
                    replacement == null -> Unit
                    index == null -> lines.add(0, "$key:$replacement")
                    else -> lines[index] = "$key:$replacement" + if (lines[index].endsWith('\r')) "\r" else ""
                }
            }
            require(options.readText() == original) { "Options changed. Close Minecraft and retry." }
            write(data)
            try {
                options.atomic(lines.joinToString("\n"))
            } catch (failure: Exception) {
                write(old)
                throw failure
            }
        } else write(data)
        advice.delete()
        next
    }

    private companion object { val lock = Any() }
}
