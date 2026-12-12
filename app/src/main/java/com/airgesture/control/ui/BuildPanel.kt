package com.airgesture.control.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.airgesture.control.BuildInformation
import com.airgesture.control.R

@Composable
internal fun BuildPanel() {
    val context = LocalContext.current
    val info = BuildInformation
    val heading = stringResource(R.string.build_heading)
    val share = stringResource(R.string.build_share)
    fun launch(intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, R.string.build_no_handler, Toast.LENGTH_SHORT).show()
        }
    }
    Text(heading, style = MaterialTheme.typography.titleLarge)
    Column(Modifier.testTag("about-build-identity"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        info.fields.forEach { (label, value) ->
            Column {
                Text(label, color = AergisColors.Muted, style = MaterialTheme.typography.labelMedium)
                Text(value, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AergisButton({
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                ClipData.newPlainText(heading, info.text))
            if (android.os.Build.VERSION.SDK_INT < 33)
                Toast.makeText(context, R.string.build_copied, Toast.LENGTH_SHORT).show()
        }, Modifier.weight(1f), primary = true) { Text(stringResource(R.string.build_copy)) }
        AergisButton({
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, info.text)
            launch(Intent.createChooser(send, share))
        }, Modifier.weight(1f)) { Text(share) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(R.string.build_view to info.buildUrl, R.string.build_changes to info.changelogUrl).forEach { (label, url) ->
            AergisButton({ url?.let { launch(Intent(Intent.ACTION_VIEW, it.toUri())) } },
                Modifier.weight(1f), enabled = url != null) { Text(stringResource(label)) }
        }
    }
    Text(stringResource(if (info.buildUrl == null) R.string.build_local else R.string.build_online),
        color = AergisColors.Muted, style = MaterialTheme.typography.bodySmall)
}
