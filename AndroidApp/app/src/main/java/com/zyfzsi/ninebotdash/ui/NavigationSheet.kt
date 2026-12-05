// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zyfzsi.ninebotdash.core.navigation.NavigationPOI
import com.zyfzsi.ninebotdash.core.navigation.NavigationStatus
import com.zyfzsi.ninebotdash.core.navigation.NavigationTravelMode
import com.zyfzsi.ninebotdash.core.telemetry.DashboardTheme
import com.zyfzsi.ninebotdash.service.DashboardUiState
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavigationSheet(
    state: DashboardUiState,
    onDismiss: () -> Unit,
    onSaveAndValidateKey: (String, (Boolean) -> Unit) -> Unit,
    onClearKey: () -> Unit,
    onTravelModeChange: (NavigationTravelMode) -> Unit,
    onSimpleModeChange: (Boolean) -> Unit,
    onDarkMapBackdropChange: (Boolean) -> Unit,
    onSdkMapBackdropChange: (Boolean) -> Unit,
    onDemoNavigationChange: (Boolean) -> Unit = {},
    onSearchSuggestions: (String) -> Unit,
    onSearchPlaces: (String) -> Unit,
    onClearSearch: (Boolean) -> Unit,
    onStartNavigation: (NavigationPOI, Boolean) -> Unit,
    onStopNavigation: () -> Unit,
    onClearRecentDestinations: () -> Unit,
    onSwitchToNavTheme: () -> Unit,
    onOpenAmapConsole: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var keyDraft by remember { mutableStateOf("") }
    var showKeyPlain by remember { mutableStateOf(false) }
    var expandKeySection by remember { mutableStateOf(!state.amapKeyConfigured) }

    var lastSubmittedQuery by remember { mutableStateOf("") }

    LaunchedEffect(searchQuery, state.amapKeyConfigured) {
        val cleaned = searchQuery.trim()
        if (cleaned.isEmpty()) {
            lastSubmittedQuery = ""
            onClearSearch(true)
            return@LaunchedEffect
        }
        if (!state.amapKeyConfigured || cleaned.length < 2) {
            onClearSearch(false)
            return@LaunchedEffect
        }
        if (cleaned == lastSubmittedQuery) return@LaunchedEffect
        delay(380L)
        onSearchSuggestions(cleaned)
    }

    ModalBottomSheet(
        onDismissRequest = {
            onClearSearch(false)
            onDismiss()
        },
        containerColor = DashColors.BgObsidian
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("高德骑行导航", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) {
                    Text("完成", color = DashColors.Cyan, fontWeight = FontWeight.Bold)
                }
            }

            if (state.isDemoMode) {
                DashCard {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("模拟导航路线演示", color = DashColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                            Text("离线实时预览组件动态插拔与整页弹性重排", color = DashColors.TextSecondary, fontSize = 12.sp)
                        }
                        Switch(
                            checked = state.demoNavigationEnabled,
                            onCheckedChange = onDemoNavigationChange
                        )
                    }
                }
            }

            if (state.isNavigationActive) {
                DashCard {
                    Text("当前骑行导航", color = DashColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        state.navHudState.destinationName.ifEmpty { "目的地" },
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        state.navigationSummaryLine,
                        color = if (state.navHudState.status == NavigationStatus.REROUTING) DashColors.Amber else DashColors.TextSecondary,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        if (!state.selectedTheme.capabilities.supportsNavigation) {
                            Button(
                                onClick = {
                                    onSwitchToNavTheme()
                                    onDismiss()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = DashColors.Cyan, contentColor = Color.Black),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("切换战机导航", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = onStopNavigation,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("结束导航", color = DashColors.Red, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                        }
                    }
                }
            }

            // Search Destination Card
            DashCard {
                Text("搜索目的地", color = DashColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("输入目的地名称，如 望京SOHO") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = DashColors.Cyan) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = {
                                searchQuery = ""
                                lastSubmittedQuery = ""
                                onClearSearch(true)
                            }) {
                                Icon(Icons.Default.Close, contentDescription = "清除", tint = DashColors.TextSecondary)
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        val q = searchQuery.trim()
                        if (q.isNotEmpty() && state.amapKeyConfigured) {
                            lastSubmittedQuery = q
                            onSearchPlaces(q)
                        }
                    }),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        val q = searchQuery.trim()
                        if (q.isNotEmpty()) {
                            lastSubmittedQuery = q
                            onSearchPlaces(q)
                        }
                    },
                    enabled = state.amapKeyConfigured && searchQuery.trim().isNotEmpty() && !state.isSearchingNavPoi && !state.isPlanningNavRoute,
                    colors = ButtonDefaults.buttonColors(containerColor = DashColors.Cyan, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.isSearchingNavPoi || state.isPlanningNavRoute) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (state.isPlanningNavRoute) "正在规划骑行路线…" else "搜索地点",
                        fontWeight = FontWeight.Bold
                    )
                }

                if (!state.amapKeyConfigured) {
                    Spacer(Modifier.height(6.dp))
                    Text("请先在下方配置您自己的高德地图 Key，即可搜索地点并开始骑行导航。", color = DashColors.Amber, fontSize = 12.sp)
                }
                state.navErrorMessage?.let { err ->
                    Spacer(Modifier.height(6.dp))
                    Text(err, color = DashColors.Red, fontSize = 12.sp)
                }
                state.navInfoMessage?.let { info ->
                    Spacer(Modifier.height(6.dp))
                    Text(info, color = DashColors.Green, fontSize = 12.sp)
                }

                if (state.navSearchResults.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("搜索结果（点击开始导航）", color = DashColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    state.navSearchResults.forEachIndexed { idx, poi ->
                        if (idx > 0) HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        PoiResultRow(
                            poi = poi,
                            enabled = !state.isPlanningNavRoute,
                            isRecent = false,
                            onClick = { onStartNavigation(poi, true) }
                        )
                    }
                } else if (state.navRecentDestinations.isNotEmpty() && searchQuery.isBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("最近目的地", color = DashColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton(onClick = onClearRecentDestinations) {
                            Text("清空", color = DashColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                    state.navRecentDestinations.forEachIndexed { idx, poi ->
                        if (idx > 0) HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        PoiResultRow(
                            poi = poi,
                            enabled = state.amapKeyConfigured && !state.isPlanningNavRoute,
                            isRecent = true,
                            onClick = { onStartNavigation(poi, true) }
                        )
                    }
                }
            }

            // Route & Map Backdrop Preferences
            DashCard {
                Text("路线与显示偏好", color = DashColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text("骑行路线类型", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                ChipRow(
                    options = listOf(
                        NavigationTravelMode.ELECTROBIKE to "电动车骑行★",
                        NavigationTravelMode.BICYCLING to "自行车骑行"
                    ),
                    selected = state.navTravelMode,
                    onSelect = onTravelModeChange
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("简易导航模式", color = Color.White, fontSize = 13.5.sp)
                        Text("仅显示超大转向箭头与剩余距离，适合小屏或强光下快速查看", color = DashColors.TextSecondary, fontSize = 11.5.sp)
                    }
                    Switch(checked = state.navSimpleModeEnabled, onCheckedChange = onSimpleModeChange)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "显示暗黑街道底图",
                            color = if (state.navSimpleModeEnabled) DashColors.TextSecondary else Color.White,
                            fontSize = 13.5.sp
                        )
                        Text(
                            if (state.navSimpleModeEnabled) "关闭简易导航模式后可显示街道底图" else "联网时加载暗黑风格实时街道底图，断网或信号弱时自动切换为路线图",
                            color = DashColors.TextSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                    Switch(
                        checked = state.navDarkMapBackdropEnabled,
                        onCheckedChange = onDarkMapBackdropChange,
                        enabled = !state.navSimpleModeEnabled
                    )
                }
            }

            // AMap SDK offscreen vector-map backdrop (crisp native rendering).
            // Only offered when the SDK initialized successfully with the current key.
            if (state.navSdkMapAvailable) {
                DashCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "高清SDK底图（实验）",
                                color = if (!state.navDarkMapBackdropEnabled) DashColors.TextSecondary else Color.White,
                                fontSize = 13.5.sp
                            )
                            Text(
                                "用高德SDK实时渲染矢量地图，比静态瓦片更清晰。需联网，较耗电",
                                color = DashColors.TextSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                        Switch(
                            checked = state.navSdkMapBackdropEnabled,
                            onCheckedChange = onSdkMapBackdropChange,
                            enabled = !state.navSimpleModeEnabled && state.navDarkMapBackdropEnabled
                        )
                    }
                }
            }

            // User-Provided Amap Key Setup
            DashCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expandKeySection = !expandKeySection }
                ) {
                    Icon(Icons.Default.Key, contentDescription = null, tint = DashColors.Cyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("高德地图 Key 配置", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                        Text(
                            if (state.amapKeyConfigured) "已配置（${state.amapKeyMasked}）" else "尚未配置，点击展开填写",
                            color = if (state.amapKeyConfigured) DashColors.Green else DashColors.Amber,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Icon(
                        if (expandKeySection) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = DashColors.TextSecondary
                    )
                }

                if (expandKeySection) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = { Text("粘贴您的高德地图 Key") },
                        singleLine = true,
                        visualTransformation = if (showKeyPlain) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKeyPlain = !showKeyPlain }) {
                                Icon(
                                    if (showKeyPlain) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "显示或隐藏",
                                    tint = DashColors.TextSecondary
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                val toSave = keyDraft
                                onSaveAndValidateKey(toSave) { ok ->
                                    if (ok) {
                                        keyDraft = ""
                                        expandKeySection = false
                                    }
                                }
                            },
                            enabled = keyDraft.trim().isNotEmpty() && !state.isValidatingAmapKey,
                            colors = ButtonDefaults.buttonColors(containerColor = DashColors.Cyan, contentColor = Color.Black),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (state.isValidatingAmapKey) {
                                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Color.Black)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (state.isValidatingAmapKey) "验证中…" else "保存并验证 Key", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                        }
                        if (state.amapKeyConfigured) {
                            OutlinedButton(onClick = {
                                onClearKey()
                                keyDraft = ""
                            }) {
                                Text("清除", color = DashColors.Red, fontSize = 12.5.sp)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text("如何准备自己的高德地图 Key（免费）：", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "1. 前往高德开放平台控制台，完成个人实名认证并创建应用；\n" +
                            "2. 点击添加 Key，服务平台务必选择「Web服务」；\n" +
                            "3. 复制生成的 Key 粘贴到上方保存即可（密钥加密保存在本机，仅在使用高德地图服务时发送给高德）。",
                        color = DashColors.TextSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(onClick = onOpenAmapConsole, modifier = Modifier.fillMaxWidth()) {
                        Text("打开高德开放平台控制台", color = DashColors.Cyan, fontSize = 12.5.sp)
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun PoiResultRow(
    poi: NavigationPOI,
    enabled: Boolean,
    isRecent: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp)
    ) {
        Icon(
            if (isRecent) Icons.Default.History else Icons.Default.Place,
            contentDescription = null,
            tint = if (isRecent) DashColors.TextSecondary else DashColors.Cyan,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(poi.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(poi.subtitle, color = DashColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        poi.distanceMeters?.let { d ->
            Spacer(Modifier.width(8.dp))
            val label = if (d < 1000.0) "${d.roundToInt()}m" else String.format(Locale.US, "%.1fkm", d / 1000.0)
            Text(label, color = DashColors.Cyan, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
    }
}
