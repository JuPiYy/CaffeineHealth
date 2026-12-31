package com.uc.caffeine.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.uc.caffeine.R
import com.uc.caffeine.data.UserSettings
import com.uc.caffeine.sync.SyncError
import com.uc.caffeine.ui.components.SettingsActionRow
import com.uc.caffeine.ui.components.SettingsSectionLabel
import com.uc.caffeine.ui.components.SettingsSwitchRow
import com.uc.caffeine.ui.viewmodel.SyncUiState
import com.uc.caffeine.util.formatTimestampToDateTime

/**
 * Settings → My data: opt-in multi-device sync against the user's own server.
 * Server URL plus register/login/logout and a manual "Sync now"; the periodic background
 * sync follows the auto-sync switch and only exists while logged in. Shares the segmented
 * settings row kit with the rest of the screen.
 */
@Composable
internal fun SyncSettingsSection(
    state: SyncUiState,
    userSettings: UserSettings,
    onServerUrlChange: (String) -> Unit,
    onRegister: (email: String, password: String) -> Unit,
    onLogin: (email: String, password: String) -> Unit,
    onLogout: () -> Unit,
    onSyncNow: () -> Unit,
    onAutoSyncChange: (Boolean) -> Unit,
    onDeleteAccount: () -> Unit,
) {
    var email by rememberSaveable { mutableStateOf(state.email) }
    // Never persisted across process death or rotation-with-save: the password must not
    // outlive the login attempt. Cleared whenever the login state changes (success/logout).
    var password by remember { mutableStateOf("") }
    var confirmDeleteAccount by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.loggedIn) {
        password = ""
    }

    val errorText = when (state.error) {
        SyncError.INVALID_URL -> stringResource(R.string.sync_error_invalid_url)
        SyncError.NETWORK -> stringResource(R.string.sync_error_network)
        SyncError.AUTH -> stringResource(R.string.sync_error_auth)
        SyncError.NOT_LOGGED_IN -> stringResource(R.string.sync_error_not_logged_in)
        SyncError.SERVER ->
            if (state.errorHttpCode > 0) stringResource(R.string.sync_error_server, state.errorHttpCode)
            else stringResource(R.string.sync_error_server_generic)
        SyncError.INVALID_RESPONSE -> stringResource(R.string.sync_error_invalid_response)
        null -> null
    }
    val statusText = when {
        errorText != null -> errorText
        !state.loggedIn -> null
        state.lastSuccessMillis <= 0L -> stringResource(R.string.sync_status_never)
        else -> stringResource(
            R.string.sync_status_last,
            formatTimestampToDateTime(state.lastSuccessMillis, userSettings),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SettingsSectionLabel(stringResource(R.string.sync_section_title))

        OutlinedTextField(
            value = state.serverUrl,
            onValueChange = onServerUrlChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            singleLine = true,
            // While logged in the URL is locked: changing it would send the existing
            // bearer token to a different host. Log out first to switch servers.
            enabled = !state.loggedIn && !state.busy,
            label = { Text(stringResource(R.string.sync_server_url_label)) },
            placeholder = { Text(stringResource(R.string.sync_server_url_placeholder)) },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
        )

        if (!state.loggedIn) {
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                singleLine = true,
                enabled = !state.busy,
                label = { Text(stringResource(R.string.sync_email_label)) },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                ),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                singleLine = true,
                enabled = !state.busy,
                label = { Text(stringResource(R.string.sync_password_label)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
            )
            SettingsActionRow(
                icon = Icons.Rounded.PersonAdd,
                title = stringResource(R.string.sync_register_action),
                summary = stringResource(R.string.sync_register_summary),
                onClick = { onRegister(email.trim(), password) },
                enabled = !state.busy && email.isNotBlank() && password.isNotEmpty() && state.serverUrl.isNotBlank(),
                index = 0,
                count = 2,
            )
            SettingsActionRow(
                icon = Icons.Rounded.Login,
                title = stringResource(R.string.sync_login_action),
                summary = stringResource(R.string.sync_login_summary),
                onClick = { onLogin(email.trim(), password) },
                enabled = !state.busy && email.isNotBlank() && password.isNotEmpty() && state.serverUrl.isNotBlank(),
                index = 1,
                count = 2,
            )
        } else {
            Text(
                text = stringResource(R.string.sync_logged_in_as, state.email),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
            )
            SettingsActionRow(
                icon = Icons.Rounded.Sync,
                title = stringResource(R.string.sync_now_action),
                summary = stringResource(R.string.sync_now_summary),
                onClick = onSyncNow,
                enabled = !state.busy,
                index = 0,
                count = 4,
            )
            SettingsSwitchRow(
                title = stringResource(R.string.sync_auto_title),
                summary = stringResource(R.string.sync_auto_summary),
                checked = state.autoSyncEnabled,
                onCheckedChange = onAutoSyncChange,
                icon = Icons.Rounded.CloudSync,
                enabled = !state.busy,
                index = 1,
                count = 4,
            )
            SettingsActionRow(
                icon = Icons.Rounded.Logout,
                title = stringResource(R.string.sync_logout_action),
                onClick = onLogout,
                enabled = !state.busy,
                index = 2,
                count = 4,
            )
            SettingsActionRow(
                icon = Icons.Rounded.DeleteForever,
                title = stringResource(R.string.sync_delete_account_action),
                summary = stringResource(R.string.sync_delete_account_summary),
                onClick = { confirmDeleteAccount = true },
                enabled = !state.busy,
                index = 3,
                count = 4,
            )
        }

        if (state.busy) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
        }
        if (statusText != null) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (errorText != null) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
        }
    }

    if (confirmDeleteAccount) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAccount = false },
            title = { Text(stringResource(R.string.sync_delete_account_dialog_title)) },
            text = { Text(stringResource(R.string.sync_delete_account_dialog_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteAccount = false
                        onDeleteAccount()
                    },
                ) {
                    Text(
                        stringResource(R.string.sync_delete_account_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAccount = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}
