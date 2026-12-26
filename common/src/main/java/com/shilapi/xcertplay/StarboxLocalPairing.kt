package com.shilapi.xcertplay

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.FileNotFoundException
import java.io.File
import java.io.IOException

/** Imports the two owner-supplied files before opening a CarPlay connection. */
internal object StarboxLocalPairing {
    private val identityNames = setOf("identity.pk8", "certificate.p7b")

    class MissingFiles : IOException()

    fun openBundledFile(context: Context, name: String) = try {
        context.assets.open("offline-mfi/$name")
    } catch (_: FileNotFoundException) {
        throw MissingFiles()
    }

    fun localFolder(context: Context): File? = context.getExternalFilesDir("carplay-pairing")

    fun importLocalFolder(context: Context, folder: File, replaceExisting: Boolean) {
        check(!StarboxCarPlay.hasSession()) { "CarPlay is active" }
        if (!identityNames.all { File(folder, it).isFile }) throw MissingFiles()
        DiPlayBootstrap.installLocal(context, replaceExisting) { name -> File(folder, name).inputStream() }
    }

    fun importFolder(context: Context, folder: Uri, replaceExisting: Boolean) {
        check(!StarboxCarPlay.hasSession()) { "CarPlay is active" }
        val resolver = context.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val files = mutableMapOf<String, Uri>()
        resolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)
                if (name !in identityNames) continue
                val file = DocumentsContract.buildDocumentUriUsingTree(folder, cursor.getString(1))
                require(files.put(name, file) == null) { "Duplicate identity file" }
            }
        }
        if (files.keys != identityNames) throw MissingFiles()
        DiPlayBootstrap.installLocal(context, replaceExisting) { name ->
            resolver.openInputStream(files.getValue(name)) ?: throw IOException("Could not open the local identity")
        }
    }
}
