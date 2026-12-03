package com.example.pockettrack.repository

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.pockettrack.data.Transaction
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.tasks.await
import java.io.File

/** Private Storage paths are shared; local URIs and public download tokens are not. */
class ReceiptRepository(private val context: Context) {
    private val storage by lazy { FirebaseStorage.getInstance() }

    suspend fun upload(userId: String, transaction: Transaction): String? {
        transaction.receiptStoragePath?.let { return it }
        val uri = transaction.receiptUri?.let(Uri::parse) ?: return null
        val path = "users/$userId/receipts/${transaction.syncId}/${transaction.updatedAt}"
        storage.reference.child(path).putFile(uri).await()
        return path
    }

    suspend fun viewUri(localUri: String?, storagePath: String?): Uri {
        if (localUri != null) {
            val uri = Uri.parse(localUri)
            if (runCatching { context.contentResolver.openInputStream(uri)?.use { } != null }.getOrDefault(false)) return uri
        }
        val userId = FirebaseAuth.getInstance().currentUser?.uid ?: error("Sign in to download this receipt")
        require(storagePath != null && storagePath.startsWith("users/$userId/receipts/")) { "Receipt is unavailable" }
        val directory = File(context.cacheDir, "receipts/$userId").apply { mkdirs() }
        val file = File(directory, storagePath.replace('/', '_'))
        if (!file.exists()) {
            val temporary = File.createTempFile("receipt", ".tmp", directory)
            try {
                storage.reference.child(storagePath).getFile(temporary).await()
                check(temporary.renameTo(file)) { "Couldn't cache receipt" }
            } finally { temporary.delete() }
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.receipts", file)
    }

    fun clearCache() { File(context.cacheDir, "receipts").deleteRecursively() }
}
