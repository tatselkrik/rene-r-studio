package com.idphoto.printing.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.idphoto.printing.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun PrintModeScreen(retryPending: (() -> Unit)?, onIdPhoto: () -> Unit, onAsa: () -> Unit, onLandscape: () -> Unit, onPrinterSetup: () -> Unit) {
    Column(Modifier.fillMaxSize().background(CanvasCream).safeDrawingPadding()
        .verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.Center) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold, color = PineDark)
        Text("Choose a photo format", color = Muted, modifier = Modifier.padding(top = 4.dp, bottom = 24.dp))
        if (retryPending != null) Button(retryPending, Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Text("Retry saving photo to Downloads")
        }
        ModeChoice("Single ID", "Square and passport photos", onIdPhoto)
        ModeChoice("ASA", "Two people · four 3 × 2 prints", onAsa)
        ModeChoice("Landscape Photo", "7 × 5 · bordered or borderless", onLandscape)
        Spacer(Modifier.height(14.dp))
        OutlinedButton(onPrinterSetup, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Printer Setup") }
    }
}

@Composable
private fun ModeChoice(title: String, detail: String, action: () -> Unit) {
    Surface(onClick = action, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        shape = RoundedCornerShape(20.dp), color = WarmWhite,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PineDark)
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = Muted)
            }
            Text("›", style = MaterialTheme.typography.headlineMedium, color = Pine)
        }
    }
}
