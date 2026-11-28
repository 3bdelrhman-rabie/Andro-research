package com.hyperresearch.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hyperresearch.android.data.settings.AppSettings
import com.hyperresearch.android.data.settings.LlmProvider

private enum class SettingsInfoTopic(val title: String, val body: String) {
    LLM(
        title = "LLM Provider Storage",
        body = "API keys are stored locally using AES-256-GCM EncryptedSharedPreferences and are only sent to your chosen provider endpoint."
    ),
    WEB_SEARCH(
        title = "Web Search Keys",
        body = "Optional API keys for Tavily, Brave Search, and Serper.dev widen discovery beyond peer-reviewed academic repositories."
    ),
    ACADEMIC(
        title = "Academic & OA APIs",
        body = "OpenAlex, Crossref, PubMed, arXiv, Unpaywall, and Europe PMC work without paid keys. Adding a polite email unlocks higher rate limits; CORE and Semantic Scholar keys optionally expand open-access full-text recovery and citation metadata."
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onSaveSettings: (AppSettings) -> Unit
) {
    var draft by remember(settings) { mutableStateOf(settings) }
    var activeInfo by remember { mutableStateOf<SettingsInfoTopic?>(null) }
    var showLlmKey by remember { mutableStateOf(false) }

    activeInfo?.let { topic ->
        AlertDialog(
            onDismissRequest = { activeInfo = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(topic.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Text(
                    text = topic.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(onClick = { activeInfo = null }) {
                    Text("Close", maxLines = 1)
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsCardHeader(
                        title = "LLM Provider",
                        hint = "Encrypted locally on device",
                        onInfoClick = { activeInfo = SettingsInfoTopic.LLM }
                    )

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        LlmProvider.entries.forEach { provider ->
                            val shortName = when (provider) {
                                LlmProvider.GEMINI -> "Gemini"
                                LlmProvider.OPENAI -> "OpenAI"
                                LlmProvider.ANTHROPIC -> "Anthropic"
                                LlmProvider.OPENROUTER -> "OpenRouter"
                            }
                            FilterChip(
                                selected = draft.llmProvider == provider,
                                onClick = {
                                    draft = draft.copy(
                                        llmProvider = provider,
                                        llmModel = provider.defaultModel,
                                        llmCustomEndpoint = provider.defaultEndpoint
                                    )
                                },
                                label = { Text(shortName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            )
                        }
                    }

                    SecretKeyField(
                        value = draft.llmApiKey,
                        onValueChange = { draft = draft.copy(llmApiKey = it) },
                        label = "API Key",
                        visible = showLlmKey,
                        onToggleVisible = { showLlmKey = !showLlmKey }
                    )

                    OutlinedTextField(
                        value = draft.llmModel,
                        onValueChange = { draft = draft.copy(llmModel = it) },
                        label = { Text("Model ID", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = draft.llmCustomEndpoint,
                        onValueChange = { draft = draft.copy(llmCustomEndpoint = it) },
                        label = { Text("Endpoint URL", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsCardHeader(
                        title = "Web Search",
                        hint = "Optional external search keys",
                        onInfoClick = { activeInfo = SettingsInfoTopic.WEB_SEARCH }
                    )

                    OutlinedTextField(
                        value = draft.tavilyApiKey,
                        onValueChange = { draft = draft.copy(tavilyApiKey = it) },
                        label = { Text("Tavily Key", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draft.braveApiKey,
                        onValueChange = { draft = draft.copy(braveApiKey = it) },
                        label = { Text("Brave Key", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draft.serperApiKey,
                        onValueChange = { draft = draft.copy(serperApiKey = it) },
                        label = { Text("Serper Key", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingsCardHeader(
                        title = "Academic APIs",
                        hint = "No API key required",
                        onInfoClick = { activeInfo = SettingsInfoTopic.ACADEMIC }
                    )

                    ProviderToggleRow("OpenAlex", draft.enableOpenAlex) { checked ->
                        draft = draft.copy(enableOpenAlex = checked)
                    }
                    ProviderToggleRow("Crossref", draft.enableCrossref) { checked ->
                        draft = draft.copy(enableCrossref = checked)
                    }
                    ProviderToggleRow("PubMed", draft.enablePubMed) { checked ->
                        draft = draft.copy(enablePubMed = checked)
                    }
                    ProviderToggleRow("arXiv", draft.enableArxiv) { checked ->
                        draft = draft.copy(enableArxiv = checked)
                    }

                    OutlinedTextField(
                        value = draft.academicPoliteEmail,
                        onValueChange = { draft = draft.copy(academicPoliteEmail = it) },
                        label = { Text("Polite Email", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    )
                    OutlinedTextField(
                        value = draft.coreApiKey,
                        onValueChange = { draft = draft.copy(coreApiKey = it) },
                        label = { Text("CORE Key (Optional)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    )
                    OutlinedTextField(
                        value = draft.semanticScholarApiKey,
                        onValueChange = { draft = draft.copy(semanticScholarApiKey = it) },
                        label = { Text("Semantic Scholar Key", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    )
                }
            }
        }

        item {
            Button(
                onClick = { onSaveSettings(draft) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SettingsCardHeader(
    title: String,
    hint: String,
    onInfoClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onInfoClick, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = "$title details",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SecretKeyField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    imageVector = if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = if (visible) "Hide key" else "Show key"
                )
            }
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ProviderToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

