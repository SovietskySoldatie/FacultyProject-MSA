package com.example.securevault.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.securevault.model.Note
import com.example.securevault.model.PrivateNote
import com.example.securevault.ui.components.VaultScreenScaffold

/**
 * Screen 6: NoteLoginScreen
 *
 * Password box is cleared upon screen-lock via [lockEpoch].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteLoginScreen(
    noteTitle: String,
    errorMessage: String?,
    onUnlock: (password: String) -> Unit,
    onBack: () -> Unit,
    lockEpoch: Int = 0,
    showBiometricButton: Boolean = false,
    biometricMethodLabel: String = "Biometrics",
    onBiometricUnlock: () -> Unit = {},
    onLockScreen: () -> Unit = {}
) {
    var password by remember(noteTitle, lockEpoch) { mutableStateOf("") }

    VaultScreenScaffold(
        topBar = {
            TopAppBar(
                title = { Text("Unlock Note") }
            )
        },
        onLockScreen = onLockScreen
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Protected Note: \"$noteTitle\"",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Note Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )

            if (!errorMessage.isNullOrEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = { onUnlock(password) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Unlock")
            }

            if (showBiometricButton) {
                Spacer(modifier = Modifier.height(12.dp))

                FilledTonalButton(
                    onClick = onBiometricUnlock,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Unlock with $biometricMethodLabel")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Back")
            }
        }
    }
}

/**
 * Screen 7: NoteMainScreen
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteMainScreen(
    note: Note,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onPrivacy: () -> Unit,
    onDelete: () -> Unit,
    onLockScreen: () -> Unit = {}
) {
    VaultScreenScaffold(
        topBar = {
            TopAppBar(
                title = { Text("View Note") }
            )
        },
        onLockScreen = onLockScreen
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
        ) {
            Text(
                text = note.title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = if (note.isPrivate()) "Status: Private Note (Protected)" else "Status: Public Note",
                style = MaterialTheme.typography.labelMedium,
                color = if (note.isPrivate()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text(
                text = note.content,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onEdit,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Edit")
                }

                Button(
                    onClick = onPrivacy,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Privacy")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Back")
                }

                Button(
                    onClick = onDelete,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Delete")
                }
            }
        }
    }
}

/**
 * Screen 8: NoteEditScreen
 *
 * Uses hoisted draft title and content so unsaved edits are preserved across
 * screen-lock and global re-authentication.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteEditScreen(
    draftTitle: String,
    draftContent: String,
    onDraftChange: (title: String, content: String) -> Unit,
    onSave: (newTitle: String, newContent: String) -> Unit,
    onBack: () -> Unit,
    onLockScreen: () -> Unit = {}
) {
    VaultScreenScaffold(
        topBar = {
            TopAppBar(
                title = { Text("Edit Note") }
            )
        },
        onLockScreen = onLockScreen
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
        ) {
            OutlinedTextField(
                value = draftTitle,
                onValueChange = { onDraftChange(it, draftContent) },
                label = { Text("Title") },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = draftContent,
                onValueChange = { onDraftChange(draftTitle, it) },
                label = { Text("Content") },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Text("Back")
                }

                Button(
                    onClick = { onSave(draftTitle, draftContent) },
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp)
                ) {
                    Text("Save")
                }
            }
        }
    }
}

/**
 * Screen 9: NotePrivacyScreen
 *
 * Pre-populates existing password when opened normally; clears password box
 * when resumed after a screen-lock ([clearedByLock] / [lockEpoch]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotePrivacyScreen(
    noteTitle: String,
    initialPassword: String,
    isCurrentlyPrivate: Boolean,
    onSavePrivacy: (passwordInput: String) -> Unit,
    onBack: () -> Unit,
    lockEpoch: Int = 0,
    clearedByLock: Boolean = false,
    onLockScreen: () -> Unit = {}
) {
    var passwordInput by remember(initialPassword, lockEpoch, clearedByLock) {
        mutableStateOf(if (clearedByLock) "" else initialPassword)
    }

    VaultScreenScaffold(
        topBar = {
            TopAppBar(
                title = { Text("Note Privacy Settings") }
            )
        },
        onLockScreen = onLockScreen
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Privacy for: \"$noteTitle\"",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (isCurrentlyPrivate) {
                    "Currently: Private Note (Password Protected)"
                } else {
                    "Currently: Public Note (Unprotected)"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (isCurrentlyPrivate) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(20.dp))

            OutlinedTextField(
                value = passwordInput,
                onValueChange = { passwordInput = it },
                label = { Text("Note Password") },
                supportingText = {
                    Text("Leave empty to make this note Public. Enter a password to make/keep it Private.")
                },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(28.dp))

            Button(
                onClick = { onSavePrivacy(passwordInput) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Save")
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Back")
            }
        }
    }
}

/**
 * Convenience overload for NotePrivacyScreen taking a domain Note object.
 */
@Composable
fun NotePrivacyScreen(
    note: Note,
    onSavePrivacy: (passwordInput: String) -> Unit,
    onBack: () -> Unit,
    lockEpoch: Int = 0,
    clearedByLock: Boolean = false,
    onLockScreen: () -> Unit = {}
) {
    val currentPassword = (note as? PrivateNote)?.password ?: ""
    NotePrivacyScreen(
        noteTitle = note.title,
        initialPassword = currentPassword,
        isCurrentlyPrivate = note.isPrivate(),
        onSavePrivacy = onSavePrivacy,
        onBack = onBack,
        lockEpoch = lockEpoch,
        clearedByLock = clearedByLock,
        onLockScreen = onLockScreen
    )
}

/**
 * Screen 10: NoteCreationScreen
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NoteCreationScreen(
    draftTitle: String,
    draftContent: String,
    privacyPassword: String,
    onDraftChange: (title: String, content: String) -> Unit,
    onOpenPrivacyScreen: (title: String, content: String) -> Unit,
    onCreateNote: (title: String, content: String, isPrivate: Boolean, password: String) -> Unit,
    onBack: () -> Unit,
    onLockScreen: () -> Unit = {}
) {
    val isPrivate = privacyPassword.isNotBlank()

    VaultScreenScaffold(
        topBar = {
            TopAppBar(
                title = { Text("New Note") }
            )
        },
        onLockScreen = onLockScreen
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val minContentHeight = (maxHeight - 88.dp).coerceAtLeast(240.dp)

                LazyColumn(
                    modifier = Modifier.fillMaxSize()
                ) {
                    // Dynamic privacy section at the top: scrolls out of view when scrolling down
                    item(key = "privacy_section") {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isPrivate) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                }
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = if (isPrivate) {
                                        "Privacy: Private (Password set)"
                                    } else {
                                        "Privacy: Public (No password)"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                TextButton(
                                    onClick = { onOpenPrivacyScreen(draftTitle, draftContent) },
                                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)
                                ) {
                                    Text("Privacy Settings")
                                }
                            }
                        }
                    }

                    // Static/sticky note title: stays pinned at top even after scrolling past privacy section
                    stickyHeader(key = "note_title_header") {
                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp)
                        ) {
                            OutlinedTextField(
                                value = draftTitle,
                                onValueChange = { onDraftChange(it, draftContent) },
                                label = { Text("Title") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                            )
                        }
                    }

                    // Scrollable note content below the static title
                    item(key = "note_content") {
                        OutlinedTextField(
                            value = draftContent,
                            onValueChange = { onDraftChange(draftTitle, it) },
                            label = { Text("Content") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = minContentHeight)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Text("Back")
                }

                Button(
                    onClick = {
                        if (draftTitle.isNotBlank()) {
                            onCreateNote(draftTitle, draftContent, isPrivate, privacyPassword)
                        }
                    },
                    enabled = draftTitle.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp)
                ) {
                    Text("Create Note")
                }
            }
        }
    }
}
