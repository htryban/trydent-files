package com.trydent.files.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.trydent.files.core.ops.InterruptedJob
import com.trydent.files.core.ops.JobKind

/** Shown where the progress card is: a job that was cut off, with what to do about it. */
@Composable
fun InterruptedCard(job: InterruptedJob, onAct: (String) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = MaterialTheme.shapes.large,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Text(job.heading(), style = MaterialTheme.typography.titleSmall)
            Text(job.howFar(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onAct("dismiss") }) { Text("Dismiss") }
                if (job.kind == JobKind.Delete) {
                    TextButton(onClick = { onAct("continue") }) { Text("Finish deleting") }
                } else {
                    if (job.canRestart) TextButton(onClick = { onAct("restart") }) { Text("Start over") }
                    if (job.canContinue) TextButton(onClick = { onAct("continue") }) { Text("Continue") }
                }
            }
        }
    }
}
