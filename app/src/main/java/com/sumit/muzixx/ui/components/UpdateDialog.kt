package com.sumit.muzixx.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.sumit.muzixx.data.network.common.UpdateChecker
import com.sumit.muzixx.utils.glassEffect

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateDialog() {
    if (UpdateChecker.showUpdateDialog) {
        val uriHandler = LocalUriHandler.current

        val isChecking = UpdateChecker.isUpdateChecking
        val isAvailable = !isChecking && UpdateChecker.isUpdateAvailable
        val isUpToDate = !isChecking &&
                !isAvailable &&
                UpdateChecker.updateStatusMessage.contains("up to date", ignoreCase = true)

        BasicAlertDialog(
            onDismissRequest = {
                if (!isChecking) UpdateChecker.dismissDialog()
            }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .shadow(
                        elevation = 24.dp,
                        shape = RoundedCornerShape(28.dp),
                        clip = false,
                        ambientColor = Color.Black.copy(alpha = 0.2f),
                        spotColor = Color.Black.copy(alpha = 0.4f)
                    )
                    .glassEffect(shape = RoundedCornerShape(28.dp))
                    .padding(24.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = when {
                            isChecking -> "Checking for updates..."
                            isAvailable -> if (UpdateChecker.latestTagName.isNotBlank()) {
                                "What's New in ${UpdateChecker.latestTagName}"
                            } else {
                                "New Update Available!"
                            }
                            isUpToDate -> "Already Updated"
                            else -> "Update Check Failed"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(bottom = 16.dp)
                    )

                    if (isChecking) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(bottom = 16.dp)
                        )
                    }

                    if (isAvailable && UpdateChecker.latestChangelogPoints.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 20.dp),
                            horizontalAlignment = Alignment.Start
                        ) {
                            Text(
                                text = "Updates & Changes",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )

                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 240.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(UpdateChecker.latestChangelogPoints) { point ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Text(
                                            text = "•",
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = parseMarkdownInline(point),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            text = UpdateChecker.updateStatusMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 24.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isAvailable) {
                            TextButton(
                                onClick = { UpdateChecker.dismissDialog() },
                                modifier = Modifier.padding(end = 8.dp)
                            ) {
                                Text("Dismiss")
                            }
                        }

                        when {
                            isChecking -> {
                                Button(enabled = false, onClick = {}) {
                                    Text("Please wait...")
                                }
                            }
                            isAvailable -> {
                                Button(
                                    onClick = {
                                        UpdateChecker.dismissDialog()
                                        // Make sure this matches GITHUB_USER in UpdateChecker.kt
                                        uriHandler.openUri("https://github.com/Sumitx5/Muzix_X/releases/latest")
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Download")
                                }
                            }
                            else -> {
                                Button(onClick = { UpdateChecker.dismissDialog() }) {
                                    Text("OK")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun parseMarkdownInline(text: String) = buildAnnotatedString {
    val parts = text.split("**")
    var isBold = false
    for (part in parts) {
        if (isBold) {
            withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) {
                append(part)
            }
        } else {
            append(part)
        }
        isBold = !isBold
    }
}