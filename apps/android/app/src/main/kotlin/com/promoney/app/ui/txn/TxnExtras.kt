package com.promoney.app.ui.txn

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.promoney.app.data.Load
import com.promoney.app.ui.components.LocalToaster
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos

/** Receipt photos attached to a transaction (private bucket, downloaded with the user's session). */
@Composable
fun ReceiptSection(txnId: String) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad(txnId) {
        val local = r.account.pendingReceipt(txnId)?.let { f -> BitmapFactory.decodeFile(f.path)?.asImageBitmap() }
        val remote = runCatching { r.account.attachments(txnId) }.getOrDefault(emptyList()).mapNotNull { a ->
            if (!a.mimeType.startsWith("image/")) return@mapNotNull null
            runCatching { r.account.attachmentBytes(a) }.getOrNull()?.let { b -> BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()?.let { a to it } }
        }
        local to remote
    }
    val ready = (data.state as? Load.Ready)?.value ?: return
    val (pending, images) = ready
    if (pending == null && images.isEmpty()) return
    var full by remember { mutableStateOf<ImageBitmap?>(null) }
    SectionCard("Receipt") {
        pending?.let {
            ReceiptImage(it) { full = it }
            Text("Saved on this device — uploads when the transaction syncs.", style = MaterialTheme.typography.bodySmall)
        }
        images.forEach { (a, img) ->
            ReceiptImage(img) { full = img }
            TextButton(onClick = { r.write({ toast(if (it == null) "Receipt removed" else "Failed: $it"); data.refresh() }) { r.account.removeAttachment(a) } }) { Text("Remove receipt") }
        }
    }
    full?.let { img ->
        Dialog(onDismissRequest = { full = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Image(img, "Receipt (full size)", Modifier.fillMaxSize().clickable { full = null }.padding(8.dp), contentScale = ContentScale.Fit)
        }
    }
}

@Composable
private fun ReceiptImage(img: ImageBitmap, open: () -> Unit) =
    Image(img, "Receipt photo — tap to enlarge", Modifier.fillMaxWidth().heightIn(max = 280.dp).clickable(onClick = open), contentScale = ContentScale.Fit)

/** Free-form labels on a transaction (e.g. "trip-murree", "office", "wedding"). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagsSection(txnId: String) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad(txnId) { r.account.tags() to r.account.transactionTags(txnId) }
    var adding by remember { mutableStateOf(false) }
    SectionCard("Tags", trailing = { TextButton(onClick = { adding = true }) { Text("Add tag") } }) {
        when (val s = data.state) {
            is Load.Ready -> {
                val (all, links) = s.value
                if (links.isEmpty()) Text("No tags. Tags group spending across categories — for a trip, a wedding or a project.", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    links.forEach { link ->
                        val name = all.firstOrNull { it.id == link.tagId }?.name ?: "tag"
                        InputChip(selected = true, onClick = {}, label = { Text("#$name") }, trailingIcon = {
                            Icon(Icons.Filled.Close, "Remove tag $name", Modifier.clickable { r.write({ data.refresh() }) { r.account.removeTag(link) } })
                        })
                    }
                }
            }
            is Load.Error -> Text("Tags need a connection.", style = MaterialTheme.typography.bodySmall)
            else -> Unit
        }
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        val existing = (data.state as? Load.Ready)?.value?.first.orEmpty()
        AlertDialog(onDismissRequest = { adding = false }, title = { Text("Add tag") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput(name, { name = it.take(40) }, "Tag name")
                if (existing.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    existing.filter { name.isBlank() || it.name.contains(name.trim(), true) }.take(12).forEach { t ->
                        AssistChip(onClick = { adding = false; r.write({ data.refresh() }) { r.account.addTag(txnId, t.id) } }, label = { Text("#${t.name}") })
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = {
            adding = false
            r.write({ if (it != null) toast("Failed: $it"); data.refresh() }) { r.account.addTag(txnId, r.account.ensureTag(name)) }
        }, enabled = name.isNotBlank()) { Text("Add") } }, dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } })
    }
}

/** All tags; tap one to see its transactions and how much was spent under it. */
@Composable
fun TagsScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    var selected by remember { mutableStateOf<com.promoney.app.data.remote.TagDto?>(null) }
    var confirmDelete by remember { mutableStateOf<com.promoney.app.data.remote.TagDto?>(null) }
    val tags = rememberLoad { r.account.tags() }
    val tagged = rememberLoad(selected?.id) {
        val t = selected ?: return@rememberLoad emptyList()
        val ids = r.account.taggedTransactionIds(t.id)
        r.ledger.transactionsBetween(java.time.LocalDate.of(1900, 1, 1), java.time.LocalDate.of(9999, 12, 31)).filter { it.id in ids }.sortedByDescending { it.txnDate }
    }
    com.promoney.app.ui.components.ScreenScaffold(selected?.let { "#${it.name}" } ?: "Tags", onBack = { if (selected != null) selected = null else back() }) { pad ->
        val sel = selected
        if (sel == null) com.promoney.app.ui.components.LoadContent(tags.state, tags.refresh, pad, tags.refreshing) { list ->
            com.promoney.app.ui.components.ListBody {
                if (list.isEmpty()) item { com.promoney.app.ui.components.EmptyState("No tags yet", "Open any transaction and tap “Add tag” — e.g. #trip, #wedding, #office.") }
                items(list.size, key = { list[it].id }) { i ->
                    val t = list[i]
                    com.promoney.app.ui.components.ListRow("#${t.name}", null, { selected = t }, trailing = {
                        TextButton(onClick = { confirmDelete = t }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    })
                }
            }
        } else com.promoney.app.ui.components.LoadContent(tagged.state, tagged.refresh, pad, tagged.refreshing) { txns ->
            com.promoney.app.ui.components.ListBody {
                item {
                    SectionCard("Total spent under #${sel.name}") {
                        if (txns.isEmpty()) Text("No transactions with this tag.")
                        txns.groupBy { it.currencyCode }.forEach { (ccy, l) ->
                            val spent = l.fold(java.math.BigDecimal.ZERO) { s, t -> when (t.kind) {
                                "expense" -> s + java.math.BigDecimal(t.amount); "refund" -> s - java.math.BigDecimal(t.amount); else -> s } }
                            com.promoney.app.ui.components.KeyMoney("Spent (after refunds)", spent, ccy)
                        }
                        Text("Transfers are not spending and are not counted.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                items(txns.size, key = { txns[it].id }) { i ->
                    val t = txns[i]
                    TxnRow(t, categories.firstOrNull { it.id == t.categoryId }?.name, accounts.firstOrNull { it.id == t.accountId }?.name) { go(com.promoney.app.ui.shell.R.txn(t.id)) }
                }
            }
        }
    }
    confirmDelete?.let { t ->
        AlertDialog(onDismissRequest = { confirmDelete = null }, title = { Text("Delete #${t.name}?") },
            text = { Text("The tag is removed from all transactions. The transactions themselves are not changed.") },
            confirmButton = { TextButton(onClick = { confirmDelete = null; r.write({ toast(if (it == null) "Tag deleted" else "Failed: $it"); tags.refresh() }) { r.account.deleteTag(t) } }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } })
    }
}
