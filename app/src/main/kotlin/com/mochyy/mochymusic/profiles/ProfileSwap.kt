// ProfileSwap.kt

package com.mochyy.mochymusic.profiles

import android.app.Application
import android.content.Context
import android.util.Log
import com.mochyy.mochymusic.importer.transfer.TransferRestore
import com.mochyy.mochymusic.utils.isMainProcess
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

// moves one profile's data out of the app's folders and another's in, at the very start of a launch before anything has a file open; see docs/notes/profiles.md
object ProfileSwap {
    private const val Tag = "ProfileSwap"
    private const val NextName = "next.json"
    private const val JournalName = "swap.json"
    private const val TrashName = "trash"
    private const val IconName = "app_icon.xml"

    // the system's own folders, the shared profile folder and a waiting import stay where they are
    private val Fixed = setOf("lib", "code_cache", "profiles")

    /** asks the next start to put [from] away (or throw it out when [drop]) and open [to]; [externalLeftovers] are song folders to delete once it's done */
    fun request(context: Context, from: String, to: String, drop: Boolean, externalLeftovers: List<File> = emptyList()) {
        val json = JSONObject()
            .put("from", from)
            .put("to", to)
            .put("drop", drop)
            .put("leftovers", JSONArray(externalLeftovers.map { it.path }))
        writeAtomically(File(Profiles.root(context), NextName), json.toString())
    }

    /** called first thing in App.attachBaseContext, before any content provider or preference is opened */
    fun applyPending(app: Application) {
        // the crash screen runs in its own process and must never move anything
        if (!isMainProcess(app)) return
        Profiles.load(app)
        val root = Profiles.root(app)
        val journalFile = File(root, JournalName)
        val nextFile = File(root, NextName)
        val pending = readJson(nextFile)
        // a request only means "leave the profile that is open now": one left over from a switch that already happened
        // would move the wrong profile's folders, so it is dropped instead of applied
        val wanted = pending?.takeIf { it.optString("from") == Profiles.activeId.value }
        val journal = readJson(journalFile) ?: wanted?.also {
            // the journal goes down before the request is cleared, so a cut in between still finishes this swap
            writeAtomically(journalFile, it.put("phase", 1).toString())
            nextFile.delete()
        } ?: run {
            // a newer request made while an older swap is still unfinished waits for that one: deleting it here would
            // silently drop the switch someone asked for, and the app would open the same profile again
            if (pending != null && journalFile.exists().not()) nextFile.delete()
            return
        }
        val finished = runCatching { swap(app, journal, journalFile) }
            .onFailure { Log.e(Tag, "Couldn't finish switching profiles", it) }
            .isSuccess
        // a swap that didn't finish put back what it moved; nothing else is thrown out until a switch actually completes,
        // in case a folder sitting in the trash is one the rollback couldn't reach
        if (finished) emptyTrashLater(app, journal.optJSONArray("leftovers"))
    }

    private fun swap(app: Application, journal: JSONObject, journalFile: File) {
        if (journal.optString("from") == journal.optString("to")) {
            journalFile.delete()
            return
        }
        val data = app.dataDir
        val trash = File(Profiles.root(app), "$TrashName/${System.nanoTime()}")
        val fixed = Fixed + TransferRestore.stagingDir(app).name

        // every move this launch made, newest last, so a failure can put the data back where it was: the app then opens on
        // whole folders instead of half of each, and the journal is left for the next start to try again
        val moved = ArrayList<Pair<File, File>>()
        fun move(entry: File, folder: File) {
            val was = entry.parentFile
            if (!moveInto(entry, folder)) throw IOException("Couldn't move ${entry.name} into ${folder.name}")
            if (was != null) moved += File(folder, entry.name) to was
        }
        try {
            swapFolders(app, journal, journalFile, data, trash, fixed, ::move)
        } catch (error: Throwable) {
            for ((now, was) in moved.asReversed()) {
                if (now.exists() && !File(was, now.name).exists()) moveInto(now, was)
            }
            throw error
        }
    }

    private fun swapFolders(
        app: Application,
        journal: JSONObject,
        journalFile: File,
        data: File,
        trash: File,
        fixed: Set<String>,
        move: (File, File) -> Unit,
    ) {
        val from = journal.getString("from")
        val to = journal.getString("to")
        val drop = journal.optBoolean("drop")
        val root = Profiles.root(app)

        if (journal.optInt("phase", 1) == 1) {
            // the launcher icon is the phone's, not a profile's, so its setting travels with every switch
            val icon = File(data, "shared_prefs/$IconName")
            if (icon.exists()) icon.copyTo(File(root, IconName), overwrite = true) else File(root, IconName).delete()
            val parked = Profiles.parkedDir(app, from)
            for (entry in data.listFiles().orEmpty()) {
                if (entry.name in fixed) continue
                // nobody's cache is kept: it would grow forever where android can't clear it
                val keep = !drop && entry.name != "cache"
                // one already parked is the real data, and this one what a start after a failed swap made in its place
                val parkedAlready = keep && File(parked, entry.name).exists()
                move(entry, if (keep && !parkedAlready) parked else trash)
            }
            writeAtomically(journalFile, journal.put("phase", 2).toString())
        }

        val waiting = Profiles.parkedDir(app, to)
        for (entry in waiting.listFiles().orEmpty()) {
            // anything here of the same name was made by a start that came before this swap finished, the parked one is real
            File(data, entry.name).takeIf { it.exists() }?.let { move(it, trash) }
            move(entry, data)
        }
        waiting.delete()
        File(root, IconName).takeIf { it.exists() }?.copyTo(File(data, "shared_prefs/$IconName").apply { parentFile?.mkdirs() }, overwrite = true)

        if (drop) {
            Profiles.remove(app, from)
            Profiles.deleteAvatars(app, from)
        }
        Profiles.setActive(app, to)
        journalFile.delete()
    }

    // a rename inside the app's own storage: instant, even for gigabytes of downloads; it never deletes, a clash is sorted out by the caller
    private fun moveInto(entry: File, folder: File): Boolean {
        folder.mkdirs()
        if (entry.renameTo(File(folder, entry.name))) return true
        Log.w(Tag, "Couldn't move ${entry.name} into ${folder.name}")
        return false
    }

    // thrown out data and a deleted profile's songs on a card go away in the background, the app starts without waiting for them
    private fun emptyTrashLater(context: Context, leftovers: JSONArray?) {
        val folders = buildList {
            add(File(Profiles.root(context), TrashName))
            leftovers?.let { for (i in 0 until it.length()) add(File(it.optString(i))) }
        }
        Thread({ folders.forEach { runCatching { it.deleteRecursively() } } }, "ProfileTrash").apply {
            priority = Thread.MIN_PRIORITY
            isDaemon = true
            start()
        }
    }

    /** deletes a closed profile's own folders; the same quiet thread does the work */
    fun deleteParked(context: Context, id: String, externalLeftovers: List<File>) {
        val trash = File(Profiles.root(context), "$TrashName/${System.nanoTime()}")
        Profiles.parkedDir(context, id).takeIf { it.exists() }?.let { moveInto(it, trash) }
        Profiles.deleteAvatars(context, id)
        emptyTrashLater(context, JSONArray(externalLeftovers.map { it.path }))
    }

    private fun readJson(file: File): JSONObject? = runCatching { JSONObject(file.readText()) }.getOrNull()
}
