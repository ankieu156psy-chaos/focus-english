package com.thanhan.focusenglish.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.thanhan.focusenglish.ui.FocusUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SyncAccountScreen(
    state: FocusUiState,
    onSignIn: (email: String, password: String) -> Unit,
    onSignUp: (email: String, password: String) -> Unit,
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit,
    onSaveGeminiKey: (String) -> Unit,
    onClearGeminiKey: () -> Unit,
    modifier: Modifier = Modifier
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var apiKeyDraft by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Firebase Delta Sync (Spark Plan)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (state.firebaseAvailable) {
                            "Trạng thái cấu hình: Đã kết nối google-services.json"
                        } else {
                            "Trạng thái cấu hình: Chưa có mobile-android/app/google-services.json"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (state.userUid != null) {
                        Text(
                            text = "Tài khoản: ${state.userEmail ?: state.userUid}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onSyncNow, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.CloudSync, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Đồng bộ ngay")
                            }
                            OutlinedButton(onClick = onSignOut) {
                                Text("Đăng xuất")
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text("Email") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Mật khẩu") },
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onSignIn(email, password) },
                                enabled = email.isNotBlank() && password.length >= 6,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Đăng nhập")
                            }
                            FilledTonalButton(
                                onClick = { onSignUp(email, password) },
                                enabled = email.isNotBlank() && password.length >= 6,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Đăng ký")
                            }
                        }
                    }

                    val syncTimeLabel = if (state.lastSyncTs > 0L) {
                        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                            .format(Date(state.lastSyncTs * 1000L))
                    } else {
                        "Chưa có"
                    }
                    Text(
                        text = "Lần đồng bộ cuối: $syncTimeLabel",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Kết quả: ${state.syncStatus}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Gemini AI Bẻ nhỏ mục tiêu (Tùy chọn)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Nhập Gemini API Key (Google AI Studio Free Tier tại aistudio.google.com) để chia nhỏ mục tiêu bằng AI. Key được mã hóa bằng Android Keystore trên máy; nếu bỏ trống, ứng dụng tự dùng chế độ chia bước offline.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (state.hasGeminiApiKey) {
                            "Trạng thái: Đã lưu an toàn (${state.maskedGeminiApiKey})"
                        } else {
                            "Trạng thái: Chưa cấu hình (đang dùng chế độ offline)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    OutlinedTextField(
                        value = apiKeyDraft,
                        onValueChange = { apiKeyDraft = it },
                        label = { Text(if (state.hasGeminiApiKey) "Nhập API Key mới để thay thế" else "Gemini API Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = {
                                onSaveGeminiKey(apiKeyDraft)
                                apiKeyDraft = ""
                            },
                            enabled = apiKeyDraft.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Lưu API Key")
                        }
                        if (state.hasGeminiApiKey) {
                            OutlinedButton(onClick = {
                                apiKeyDraft = ""
                                onClearGeminiKey()
                            }) {
                                Text("Xóa Key")
                            }
                        }
                    }
                }
            }
        }
    }
}
