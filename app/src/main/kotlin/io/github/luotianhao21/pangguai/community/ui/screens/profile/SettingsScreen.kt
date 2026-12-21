package io.github.luotianhao21.pangguai.community.ui.screens.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.components.NoticeTone
import io.github.luotianhao21.pangguai.community.ui.components.PgListRow
import io.github.luotianhao21.pangguai.community.ui.components.PgNotice
import io.github.luotianhao21.pangguai.community.ui.components.PgSegmented
import io.github.luotianhao21.pangguai.community.ui.components.PgTopBar
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import io.github.luotianhao21.pangguai.community.ui.model.ThemeMode
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiRadius
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSizes
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSpacing
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 设置：主题模式、减少动效、同步与版本信息。全部通过 actions 回传，UI 不自行持久化。 */
@Composable
fun SettingsScreen(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
) {
    val appearance = state.profile.appearance
    Column(modifier = modifier.fillMaxSize()) {
        PgTopBar(
            title = "设置",
            subtitle = "外观、动效与数据",
            onBack = actions::closeSettings,
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PangGuaiSpacing.pageHorizontal)
                .padding(top = PangGuaiSpacing.xs, bottom = PangGuaiSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm),
        ) {
            SectionLabel("主题模式")
            PgSegmented(
                options = ThemeMode.entries.toList(),
                selected = appearance.themeMode,
                label = { it.label },
                onSelect = actions::setThemeMode,
            )
            SectionLabel("动效")
            Card(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = PangGuaiRadius.card,
                colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
            ) {
                PgListRow(
                    icon = PgIcons.theme,
                    title = "减少动效",
                    subtitle = "关闭页面过渡、卡片抬起、扫描线与数字滚动，只保留状态切换",
                    trailing = {
                        Switch(
                            checked = appearance.reduceMotion,
                            onCheckedChange = actions::setReduceMotion,
                        )
                    },
                )
            }
            if (appearance.systemReduceMotion) {
                PgNotice(
                    text = "系统无障碍设置已请求减少动效，本应用已自动遵循。",
                    tone = NoticeTone.Neutral,
                )
            }
            SectionLabel("数据")
            Card(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = PangGuaiRadius.card,
                colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
            ) {
                // 未登录时同步按钮不可点；已登录但社区未连时可点一次“重试”（只尝试一次，不循环）。
                val bound = state.profile.account.binding == io.github.luotianhao21.pangguai.community.ui.model.AccountBinding.Bound
                val syncEnabled = state.profile.sync.enabled
                PgListRow(
                    icon = PgIcons.sync,
                    title = "立即同步",
                    subtitle = when {
                        !bound -> "登录胖乖账号后可同步"
                        !syncEnabled -> state.profile.sync.reason ?: "社区同步暂不可用，可点此重试"
                        else -> state.profile.sync.message
                            ?: "把本地的历史、文件夹与备注推送到同步服务端"
                    },
                    trailingText = when {
                        !bound -> "需登录"
                        !syncEnabled -> "暂不可用"
                        else -> state.profile.sync.state.label
                    },
                    onClick = if (bound) actions::syncNow else null,
                )
                PgListRow(
                    icon = PgIcons.cloud,
                    title = "上游访问",
                    subtitle = state.profile.upstream.message
                        ?: "设备实时状态与订单需要上游访问配置",
                    trailingText = if (state.profile.upstream.configured) "已配置" else "未配置",
                )
            }
            SectionLabel("关于")
            Card(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = PangGuaiRadius.card,
                colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
            ) {
                PgListRow(
                    icon = PgIcons.info,
                    title = "版本",
                    subtitle = "胖乖生活社区版（非官方客户端）",
                    trailingText = state.profile.appVersion,
                )
            }
            Spacer(Modifier.height(PangGuaiSpacing.sm))
            Text(
                text = "减少动效开关只影响本应用；系统级动画由系统设置决定。",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.subtitle,
        color = MiuixTheme.colorScheme.onBackgroundVariant,
        modifier = Modifier.padding(top = PangGuaiSpacing.sm),
    )
}

/**
 * 登录胖乖账号：**手机号 + 短信验证码**。
 *
 * 协议依据：官方 `user/smsCode`（phone, template）下发短信码，`user/reg`（channel, phone, verify）
 * 完成登录/注册合一（见 `docs/reverse/official/01-identity-auth.md` §4）。没有密码字段。
 *
 * 边界与诚实性：
 * - 验证码只在本机内存里交给核心层，由核心层直连官方网关；本项目服务端不接收、不落盘。
 * - 上游未配置时发码与提交都禁用并给原因，不让用户把"配置缺失"误读成"手机号错"。
 * - 上游要求图形/行为验证时（`requiresCaptcha`）如实提示，不静默重试。
 * - 倒计时以 `resendCooldownSeconds` 为初值在本机逐秒递减：核心层只需在发码成功后写入服务端冷却。
 */
@Composable
fun LoginScreen(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
) {
    val login = state.login
    val blocked = login.blockedReason != null

    var cooldown by remember(login.resendCooldownSeconds) {
        mutableIntStateOf(login.resendCooldownSeconds)
    }
    LaunchedEffect(login.resendCooldownSeconds) {
        cooldown = login.resendCooldownSeconds
        while (cooldown > 0) {
            delay(1_000)
            cooldown -= 1
        }
    }

    // 核心层若自己逐秒递减状态，取两者较小值也不会出现“双重倒计时”跳秒。
    val effectiveCooldown = minOf(cooldown, login.resendCooldownSeconds)
    val canSendCode = login.phoneValid && !login.sendingCode && effectiveCooldown <= 0 && !blocked
    val canSubmit = login.canSubmit

    Column(modifier = modifier.fillMaxSize()) {
        PgTopBar(
            title = "登录胖乖账号",
            subtitle = "手机号 + 短信验证码",
            onBack = actions::closeLogin,
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PangGuaiSpacing.pageHorizontal)
                .padding(top = PangGuaiSpacing.xs, bottom = PangGuaiSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm),
        ) {
            PgNotice(
                text = "验证码由胖乖官方网关下发，只在本机内存短暂保存；本应用服务端不接收手机号验证码。",
                tone = NoticeTone.Neutral,
            )
            if (login.blockedReason != null) {
                PgNotice(
                    text = login.blockedReason,
                    tone = NoticeTone.Warning,
                )
            }
            if (login.requiresCaptcha) {
                PgNotice(
                    text = "上游要求先完成图形/行为验证，验证通过后才能继续获取短信验证码。",
                    tone = NoticeTone.Warning,
                    actionLabel = "重新获取",
                    onAction = actions::requestLoginCode,
                )
            }
            if (login.hint != null && login.error == null) {
                PgNotice(text = login.hint, tone = NoticeTone.Success)
            }
            if (login.error != null) {
                PgNotice(text = login.error, tone = NoticeTone.Error)
            }

            TextField(
                value = login.phone,
                onValueChange = { raw -> actions.updateLoginPhone(raw.filter { it.isDigit() }.take(11)) },
                label = "手机号",
                singleLine = true,
                enabled = !login.submitting,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm),
            ) {
                TextField(
                    value = login.code,
                    onValueChange = { raw ->
                        actions.updateLoginCode(
                            raw.filter { it.isDigit() }.take(io.github.luotianhao21.pangguai.community.ui.model.LoginState.CODE_MAX_LENGTH),
                        )
                    },
                    label = "短信验证码",
                    singleLine = true,
                    enabled = !login.submitting,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = when {
                        login.sendingCode -> "发送中…"
                        effectiveCooldown > 0 -> "${effectiveCooldown}s 后重发"
                        else -> "获取验证码"
                    },
                    onClick = actions::requestLoginCode,
                    enabled = canSendCode,
                    minHeight = PangGuaiSizes.touchTarget,
                )
            }
            Button(
                onClick = actions::submitLogin,
                colors = ButtonDefaults.buttonColorsPrimary(),
                enabled = canSubmit,
                minHeight = PangGuaiSizes.touchTarget,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = when {
                        login.submitting -> "登录中…"
                        blocked -> "上游未配置，暂不可登录"
                        else -> "登录"
                    },
                    style = MiuixTheme.textStyles.button,
                )
            }
            if (!login.phoneValid && login.phone.isNotEmpty()) {
                Text(
                    text = "请输入 11 位中国大陆手机号",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
            Text(
                text = "首次登录会自动完成注册；登录成功后设备实时状态、项目价格与订单从上游获取，" +
                    "本地历史与文件夹按账号标识与服务端同步。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}
