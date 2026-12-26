package com.repvitals

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

internal const val BACKUP_NAME = "bandvitals-backup.zip"

/** On Today when a week of readings has no backup, or the chosen file stopped working. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackupReminder(vm: MainViewModel) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(vm::saveBackup) }
    val b = vm.backup
    if (b.failed && b.at != null) Panel("Your backup stopped working") { Note("The file may have been moved or deleted."); QuietButton("Save a new one") { save.launch(BACKUP_NAME) } }
    else if (vm.backupMissing) Panel("No backup yet") {
        Note("Your readings are only on this phone. One file in a place such as Google Drive keeps them if the phone is lost.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { QuietButton("Save a backup") { save.launch(BACKUP_NAME) }; QuietButton("Not now") { vm.backupLater() } }
    }
}

/** Whether the backup file is locked, and the way to change that. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackupPassword(vm: MainViewModel) {
    if (vm.closed != null) { OpenLocked(vm); return }
    var asking by remember { mutableStateOf(false) }; var removing by remember { mutableStateOf(false) }
    Line("Password", if (vm.backup.locked) "On" else "Off", if (vm.backup.locked) "Nobody can read the file without it" else "Anyone who gets the file can read your health data")
    if (vm.unlocking && vm.closed == null) Note("Writing your backup…", Muted)
    else if (asking) PasswordEntry("Lock your backup", "Use at least ${Lock.SHORTEST} characters and write it down. If you forget it, nobody can open the backup, not even this app.", "Lock it", false, null, true, { asking = false }) { asking = false; vm.lockBackup(it) }
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QuietButton(if (vm.backup.locked) "Change password" else "Set a password") { asking = true }
        if (vm.backup.locked) QuietButton("Remove password") { removing = true }
    }
    if (removing) Question("Remove the password?", "Anyone who gets the file can then read your health data.", "Remove", "Cancel", { removing = false }) { removing = false; vm.lockBackup(null) }
}

/** A chosen backup turned out to be locked. */
@Composable
internal fun OpenLocked(vm: MainViewModel) = PasswordEntry("This backup is locked", "Type the password you gave it.", "Open", vm.unlocking, vm.wrong, false, { vm.closed = null; vm.wrong = null }) { vm.unlock(it) }

/** Asks for a password. It stays readable while you type: a typing mistake here would lock you out later. */
@Composable
internal fun PasswordEntry(title: String, text: String, yes: String, busy: Boolean, wrong: String?, new: Boolean, cancel: () -> Unit, go: (String) -> Unit) {
    var word by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(title, Modifier.semantics { heading() }, style = body(17, Ink, 600)); Note(text)
        Entry("Password", word, wrong, type = KeyboardType.Password) { word = it }
        Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(8.dp)) { MainButton(if (busy) "Opening…" else yes, !busy && word.length >= if (new) Lock.SHORTEST else 1) { go(word) }; QuietButton("Cancel", click = cancel) }
    }
}
