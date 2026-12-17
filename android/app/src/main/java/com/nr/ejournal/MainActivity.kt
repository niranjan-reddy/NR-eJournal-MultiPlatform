package com.nr.ejournal

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID

data class JournalEntry(
    val id: String = UUID.randomUUID().toString(),
    val occurredOn: String = LocalDate.now().toString(),
    val dateEntered: String = Instant.now().toString(),
    val subject: String = "",
    val journal: String = "",
    val attachments: List<JournalAttachment> = emptyList(),
)

data class JournalAttachment(
    val name: String,
    val type: String,
    val size: Int,
    val dataUrl: String,
)

class MainActivity : ComponentActivity() {
    private val api by lazy { JournalApiClient(applicationContext) }
    private val entries = mutableStateListOf<JournalEntry>()
    private var email by mutableStateOf("")
    private var loggedIn by mutableStateOf(false)
    private var provider by mutableStateOf("onedrive")
    private var driveConnected by mutableStateOf(false)
    private var errorMessage by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        email = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("email", "") ?: ""
        setContent {
            MaterialTheme {
                JournalApp(
                    loggedIn = loggedIn,
                    email = email,
                    provider = provider,
                    driveConnected = driveConnected,
                    errorMessage = errorMessage,
                    entries = entries,
                    onAuthenticate = ::authenticate,
                    onLogout = ::logout,
                    onConnectDrive = ::connectDrive,
                    onRefreshDrive = ::refreshDrive,
                    onSave = ::saveEntry,
                    onDelete = ::deleteEntry,
                )
            }
        }
        if (api.hasSession()) {
            lifecycleScope.launch {
                try {
                    email = api.currentUser().getString("email")
                    loggedIn = true
                    loadJournal()
                } catch (error: JournalApiException) {
                    if (error.statusCode == 401) api.clearSession()
                    errorMessage = if (error.statusCode == 401) {
                        "Your session expired. Log in again."
                    } else {
                        "The journal service is unavailable. Your saved session has been kept."
                    }
                } catch (error: Exception) {
                    errorMessage = "Unable to restore the saved session: ${error.message}"
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (loggedIn) lifecycleScope.launch { refreshDrive() }
    }

    private fun authenticate(address: String, password: String, selectedProvider: String, register: Boolean) {
        lifecycleScope.launch {
            errorMessage = ""
            try {
                val response = api.authenticate(address.trim(), password, register)
                email = response.getJSONObject("user").getString("email")
                provider = selectedProvider
                loggedIn = true
                loadJournal()
                if (register) connectDrive(selectedProvider)
            } catch (error: Exception) {
                errorMessage = error.message ?: "Unable to authenticate."
            }
        }
    }

    private fun logout() {
        lifecycleScope.launch {
            try {
                api.logout()
            } catch (error: Exception) {
                errorMessage = "Unable to revoke the session on the server: ${error.message}"
            } finally {
                loggedIn = false
                driveConnected = false
                entries.clear()
                email = ""
            }
        }
    }

    private suspend fun loadJournal() {
        entries.clear()
        entries.addAll(api.entries())
        refreshDrive()
    }

    private fun connectDrive(selectedProvider: String = provider) {
        lifecycleScope.launch {
            try {
                provider = selectedProvider
                val authorizationUrl = api.authorize(selectedProvider)
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authorizationUrl)))
            } catch (error: Exception) {
                errorMessage = error.message ?: "Cloud-drive authorization could not start."
            }
        }
    }

    private suspend fun refreshDrive() {
        try {
            val status = api.driveStatus()
            driveConnected = status.optBoolean("connected")
            provider = status.optString("provider", provider)
            errorMessage = status.optString("sync_error", "")
        } catch (error: Exception) {
            errorMessage = error.message ?: "Unable to refresh cloud-drive status."
        }
    }

    private fun saveEntry(entry: JournalEntry, onSaved: () -> Unit) {
        lifecycleScope.launch {
            try {
                api.save(entry)
                val index = entries.indexOfFirst { it.id == entry.id }
                if (index >= 0) entries[index] = entry else entries.add(entry)
                refreshDrive()
                onSaved()
            } catch (error: Exception) {
                errorMessage = error.message ?: "Unable to save this entry."
            }
        }
    }

    private fun deleteEntry(id: String) {
        lifecycleScope.launch {
            try {
                api.delete(id)
                entries.removeAll { it.id == id }
                refreshDrive()
            } catch (error: Exception) {
                errorMessage = error.message ?: "Unable to delete this entry."
            }
        }
    }

    companion object {
        private const val PREFS = "nr_journal"
    }
}

@Composable
private fun JournalApp(
    loggedIn: Boolean,
    email: String,
    provider: String,
    driveConnected: Boolean,
    errorMessage: String,
    entries: List<JournalEntry>,
    onAuthenticate: (String, String, String, Boolean) -> Unit,
    onLogout: () -> Unit,
    onConnectDrive: (String) -> Unit,
    onRefreshDrive: () -> Unit,
    onSave: (JournalEntry, () -> Unit) -> Unit,
    onDelete: (String) -> Unit,
) {
    var month by remember { mutableStateOf(LocalDate.now().withDayOfMonth(1)) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var editorEntry by remember { mutableStateOf<JournalEntry?>(null) }
    var isNewEntry by remember { mutableStateOf(false) }
    var selectedDelete by remember { mutableStateOf<JournalEntry?>(null) }
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("◩  eJournal", style = MaterialTheme.typography.titleLarge)
                if (loggedIn) TextButton(onClick = onLogout) { Text("Log out") }
            }
            Spacer(Modifier.height(20.dp))
            if (!loggedIn) {
                AuthView(provider, onAuthenticate, errorMessage)
            } else if (editorEntry != null) {
                EntryEditor(
                    editorEntry!!,
                    isNewEntry,
                    errorMessage = errorMessage,
                    onSave = { entry, onSaved -> onSave(entry) { onSaved(); editorEntry = null } },
                    onCancel = { editorEntry = null }
                )
            } else {
                Text("Your journal", style = MaterialTheme.typography.headlineMedium)
                Text("$email · your journal is private to your account", style = MaterialTheme.typography.bodyMedium)
                if (errorMessage.isNotBlank()) Text(errorMessage, color = MaterialTheme.colorScheme.error)
                var driveProvider by remember(provider) { mutableStateOf(provider) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ProviderPicker(driveProvider, onSelect = { driveProvider = it })
                    TextButton(onClick = {
                        if (driveConnected) onRefreshDrive() else onConnectDrive(driveProvider)
                    }) {
                        Text(if (driveConnected) "Drive connected · refresh" else "Connect drive")
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { month = month.minusMonths(1) }) { Text("‹") }
                    Text("${month.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${month.year}", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { month = month.plusMonths(1) }) { Text("›") }
                }
                MonthPicker(month, entries) { date -> selectedDate = date; month = date.withDayOfMonth(1) }
                Text(
                    "Entries on ${selectedDate.format(DateTimeFormatter.ofPattern("MMMM d, yyyy"))}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                LazyColumn(Modifier.weight(1f)) {
                    items(entries.filter { it.occurredOn == selectedDate.toString() }, key = { it.id }) { entry ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { editorEntry = entry; isNewEntry = false }) {
                            Column(Modifier.padding(14.dp)) {
                                Text(entry.subject.ifBlank { "Untitled entry" }, style = MaterialTheme.typography.titleMedium)
                                Text(entry.journal, maxLines = 3, style = MaterialTheme.typography.bodyMedium)
                                Text("${entry.attachments.size} attachment(s)", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { selectedDelete = entry }) { Text("Delete") }
                            }
                        }
                    }
                }
                Button(
                    onClick = {
                        isNewEntry = true
                        editorEntry = JournalEntry(occurredOn = selectedDate.toString())
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("+ New journal entry") }
            }
        }
    }
    selectedDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { selectedDelete = null },
            title = { Text("Delete this entry?") },
            text = { Text("“${entry.subject.ifBlank { "Untitled entry" }}” will be deleted from your account.") },
            confirmButton = {
                TextButton(onClick = { onDelete(entry.id); selectedDelete = null }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { selectedDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AuthView(
    initialProvider: String,
    onAuthenticate: (String, String, String, Boolean) -> Unit,
    errorMessage: String
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf(initialProvider) }
    var register by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxWidth()) {
        Text(if (register) "Create your account" else "Welcome back", style = MaterialTheme.typography.headlineMedium)
        Text("Use the same email and password on your other devices.")
        Spacer(Modifier.height(18.dp))
        OutlinedTextField(
            email,
            { email = it },
            label = { Text("Email address") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            password,
            { password = it },
            label = { Text("Password (12+ characters)") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth()
        )
        if (register) ProviderPicker(provider, onSelect = { provider = it })
        if (errorMessage.isNotBlank()) Text(errorMessage, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { onAuthenticate(email, password, provider, register) },
            enabled = email.contains("@") && password.length >= 12,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (register) "Create account & connect drive" else "Log in") }
        TextButton(onClick = { register = !register }) {
            Text(if (register) "I already have an account" else "Create account instead")
        }
    }
}

@Composable
private fun ProviderPicker(provider: String, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        OutlinedButton(onClick = { expanded = true }) { Text("Drive: ${providerLabel(provider)}") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf("onedrive", "google-drive", "dropbox").forEach { value ->
                DropdownMenuItem(
                    text = { Text(providerLabel(value)) },
                    onClick = { onSelect(value); expanded = false }
                )
            }
        }
    }
}

private fun providerLabel(provider: String): String = when (provider) {
    "google-drive" -> "Google Drive"
    "dropbox" -> "Dropbox"
    else -> "OneDrive"
}

@Composable
private fun MonthPicker(month: LocalDate, entries: List<JournalEntry>, onSelect: (LocalDate) -> Unit) {
    val offset = month.dayOfWeek.value - 1
    val days = month.lengthOfMonth()
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach { Text(it) }
        }
        for (week in 0..5) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (weekday in 0..6) {
                    val day = week * 7 + weekday - offset + 1
                    if (day in 1..days) {
                        val date = month.withDayOfMonth(day)
                        val count = entries.count { it.occurredOn == date.toString() }
                        Column(
                            Modifier.weight(1f).clickable { onSelect(date) }.padding(vertical = 4.dp),
                            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
                        ) {
                            Text(day.toString())
                            Text(if (count > 0) "• $count" else " ", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryEditor(
    existing: JournalEntry,
    isNew: Boolean,
    errorMessage: String,
    onSave: (JournalEntry, () -> Unit) -> Unit,
    onCancel: () -> Unit
) {
    var occurredOn by remember(existing.id) { mutableStateOf(existing.occurredOn) }
    var subject by remember(existing.id) { mutableStateOf(existing.subject) }
    var journal by remember(existing.id) { mutableStateOf(existing.journal) }
    var attachments by remember(existing.id) { mutableStateOf(existing.attachments) }
    var discardConfirm by remember { mutableStateOf(false) }
    var datePickerOpen by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val selectedMillis = runCatching {
        LocalDate.parse(occurredOn).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }.getOrDefault(System.currentTimeMillis())
    val datePickerState = rememberDatePickerState(initialSelectedDateMillis = selectedMillis)
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch {
            try {
                val added = withContext(Dispatchers.IO) { readAttachments(context, uris) }
                if (attachments.size + added.size > 10) error("An entry can have at most 10 attachments.")
                attachments = attachments + added
                validationError = ""
            } catch (error: Exception) {
                validationError = error.message ?: "Unable to read selected attachments."
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Text(if (isNew) "What’s on your mind?" else "Your journal entry", style = MaterialTheme.typography.headlineSmall)
        OutlinedButton(onClick = { datePickerOpen = true }, modifier = Modifier.fillMaxWidth()) {
            Text("When Occurred: $occurredOn")
        }
        OutlinedTextField(subject, { subject = it }, label = { Text("Subject") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            journal,
            { journal = it },
            label = { Text("Journal") },
            minLines = 6,
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        TextButton(onClick = { attachmentPicker.launch(arrayOf("image/*", "application/pdf", "text/plain", "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")) }) {
            Text("Add images or documents")
        }
        attachments.forEachIndexed { index, attachment ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${attachment.name} · ${attachment.size / 1024} KB")
                TextButton(onClick = {
                    attachments = attachments.filterIndexed { position, _ -> position != index }
                }) { Text("Remove") }
            }
        }
        if (validationError.isNotBlank()) Text(validationError, color = MaterialTheme.colorScheme.error)
        if (errorMessage.isNotBlank()) Text(errorMessage, color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton(onClick = { discardConfirm = true }) { Text("Discard") }
            Button(
                onClick = {
                    if (journal.isBlank()) validationError = "Enter journal text before saving."
                    else onSave(existing.copy(occurredOn = occurredOn, subject = subject, journal = journal, attachments = attachments)) {
                        onCancel()
                    }
                },
                enabled = journal.isNotBlank()
            ) { Text("Save") }
        }
    }
    if (datePickerOpen) {
        DatePickerDialog(
            onDismissRequest = { datePickerOpen = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { millis ->
                        occurredOn = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toString()
                    }
                    datePickerOpen = false
                }) { Text("Choose date") }
            },
            dismissButton = { TextButton(onClick = { datePickerOpen = false }) { Text("Cancel") } }
        ) { DatePicker(state = datePickerState) }
    }
    if (discardConfirm) {
        AlertDialog(
            onDismissRequest = { discardConfirm = false },
            title = { Text("Discard changes?") },
            text = { Text("Unsaved changes to this entry will be lost.") },
            confirmButton = { TextButton(onClick = { discardConfirm = false; onCancel() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { discardConfirm = false }) { Text("Keep editing") } }
        )
    }
}

private fun readAttachments(context: Context, uris: List<Uri>): List<JournalAttachment> =
    uris.map { uri ->
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: "attachment"
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > 5 * 1024 * 1024) error("$name exceeds the 5 MB per-file limit.")
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        } ?: error("Unable to read $name.")
        val type = context.contentResolver.getType(uri) ?: "application/octet-stream"
        JournalAttachment(name, type, bytes.size, "data:$type;base64,${Base64.getEncoder().encodeToString(bytes)}")
    }
