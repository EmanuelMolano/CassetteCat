package `in`.caffeinelabs.cassettecat.ui.screens.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.composables.icons.lucide.R
import `in`.caffeinelabs.cassettecat.R as AppR
import `in`.caffeinelabs.cassettecat.data.streaming.CredentialStore
import `in`.caffeinelabs.cassettecat.ui.components.AppDialog

// The key is encrypted on this phone and left out of backups.
@Composable
internal fun DeepSeekKeyRow() {
    val context = LocalContext.current
    val store = remember { CredentialStore(context.applicationContext) }
    var saved by remember { mutableStateOf(store.getDeepSeekKey() != null) }
    var asking by remember { mutableStateOf(false) }
    NavigationRow(
        title = stringResource(AppR.string.customization_deepseek_key),
        subtitle = stringResource(
            if (saved) AppR.string.customization_deepseek_key_saved else AppR.string.customization_deepseek_key_missing
        ),
        iconRes = R.drawable.lucide_ic_key,
        onClick = { asking = true }
    )
    if (asking) {
        var text by remember { mutableStateOf("") }
        AppDialog(
            title = stringResource(AppR.string.customization_deepseek_key),
            message = stringResource(AppR.string.customization_deepseek_key_help),
            onDismiss = { asking = false },
            confirmLabel = stringResource(AppR.string.customization_deepseek_key_save),
            confirmEnabled = text.isNotBlank(),
            onConfirm = {
                store.saveDeepSeekKey(text.trim())
                saved = true
                asking = false
            },
            dismissLabel = stringResource(AppR.string.customization_deepseek_key_cancel)
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            if (saved) {
                TextButton(onClick = {
                    store.clearDeepSeekKey()
                    saved = false
                    asking = false
                }) {
                    Text(stringResource(AppR.string.customization_deepseek_key_remove))
                }
            }
        }
    }
}
