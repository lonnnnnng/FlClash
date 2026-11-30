package com.lonnnnnng.flclash.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.lonnnnnng.flclash.R

/** 作者 long：配置编辑和扩展使用整页导航层级，让键盘、长表单和子编辑器共享完整手机视口。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileEditorPage(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit = {},
    dismissButton: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    backTag: String = "profile_editor_back",
    bottomBar: (@Composable () -> Unit)? = null,
    topBarSearch: ProfileEditorSearchState? = null,
    navigationButtonSurface: Boolean = false,
    navigationButtonSize: Dp = 44.dp,
    searchActionFirst: Boolean = false,
    containerColor: androidx.compose.ui.graphics.Color = dashboardPageColor(),
    toolbarHeight: Dp = 64.dp,
    bodyBehindToolbar: Boolean = false,
) {
    LocalEmbeddedProfilePage.current?.let { page ->
        EmbeddedProfileEditorPage(page, onDismissRequest, title, text, confirmButton, backTag, contentPadding, bottomBar, topBarSearch,
            navigationButtonSize)
        return
    }
    ProfileEditorWindow(onDismissRequest) {
        ProfileEditorPageContent(onDismissRequest, title, text, confirmButton, dismissButton, contentPadding,
            backTag, bottomBar, topBarSearch, navigationButtonSurface, navigationButtonSize, searchActionFirst,
            containerColor, toolbarHeight, bodyBehindToolbar)
    }
}

/** 作者 long：分离窗口和页面布局，让多级编辑共用焦点、系统栏及加密保存树，不为退场页再建Dialog。 */
@Composable
internal fun ProfileEditorWindow(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val draftRegistry = rememberEditorWindowRegistry()
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
      ProvideEditorWindowRegistry(draftRegistry) {
        val view = LocalView.current
        val window = (view.parent as? DialogWindowProvider)?.window
        val entrance = remember { Animatable(0f) }
        LaunchedEffect(Unit) { entrance.animateTo(1f, tween(450, easing = LinearEasing)) }
        SideEffect { window?.setWindowAnimations(R.style.KClash_ProfilePageAnimation) }
        val lightBars = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        DisposableEffect(window, lightBars) {
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            val status = controller?.isAppearanceLightStatusBars
            val navigation = controller?.isAppearanceLightNavigationBars
            // 作者 long：整页 Dialog 有独立 Window，主题切换必须同步它自己的系统栏，否则浅色编辑页的白色状态图标不可读。
            controller?.isAppearanceLightStatusBars = lightBars
            controller?.isAppearanceLightNavigationBars = lightBars
            onDispose {
                if (status != null) controller.isAppearanceLightStatusBars = status
                if (navigation != null) controller.isAppearanceLightNavigationBars = navigation
            }
        }
        Box(Modifier.fillMaxSize().graphicsLayer {
            // 作者 long：窗口只做一次初始入场；其内各级页面由同一动画同时移动标题、操作区和正文。
            translationX = size.width * .25f * (1f - SheetPageEasing.transform(entrance.value))
            val fade = ((entrance.value - .15f) / .4f).coerceIn(0f, 1f)
            alpha = 1f - (1f - fade) * (1f - fade) * (1f - fade)
        }) { content() }
      }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileEditorPageContent(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit = {},
    dismissButton: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    backTag: String = "profile_editor_back",
    bottomBar: (@Composable () -> Unit)? = null,
    topBarSearch: ProfileEditorSearchState? = null,
    navigationButtonSurface: Boolean = false,
    navigationButtonSize: Dp = 44.dp,
    searchActionFirst: Boolean = false,
    containerColor: androidx.compose.ui.graphics.Color = dashboardPageColor(),
    toolbarHeight: Dp = 64.dp,
    bodyBehindToolbar: Boolean = false,
) {
    val searchFocus = remember { FocusRequester() }
    ProfileEditorSearchFocus(topBarSearch, searchFocus)
    androidx.activity.compose.BackHandler(enabled = topBarSearch?.expanded == true) {
        topBarSearch?.onQueryChange?.invoke("")
        topBarSearch?.onExpandedChange?.invoke(false)
    }
    Scaffold(
        modifier = Modifier.fillMaxSize().testTag("profile_editor_page"),
        containerColor = containerColor,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                expandedHeight = toolbarHeight,
                title = {
                    if (topBarSearch != null) {
                        AnimatedContent(topBarSearch.expanded, transitionSpec = {
                            fadeIn(tween(180)) togetherWith fadeOut(tween(80))
                        }, label = "profileEditorSearchTitle") { searching ->
                            if (searching) ProfileEditorSearchInput(topBarSearch, searchFocus,
                                Modifier.fillMaxWidth().height(44.dp).testTag("profile_top_search"))
                            else Box(Modifier.testTag("profile_page_title")) { title() }
                        }
                    } else Box(Modifier.padding(start = if (navigationButtonSurface) 8.dp else 0.dp)
                        .testTag("profile_page_title")) { title() }
                },
                navigationIcon = {
                    val modifier = if (navigationButtonSurface) {
                        Modifier.padding(start = 12.dp).size(navigationButtonSize)
                            .background(dashboardCardColor(), CircleShape)
                    } else Modifier
                    IconButton(onClick = onDismissRequest, modifier = modifier.testTag(backTag)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, modifier = Modifier.testTag("action:返回"))
                } },
                actions = {
                    if (searchActionFirst) topBarSearch?.let { ProfileEditorSearchToggle(it, surface = true) }
                    confirmButton()
                    if (!searchActionFirst) topBarSearch?.let { ProfileEditorSearchToggle(it) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = containerColor),
            )
        },
    ) { padding ->
        // 作者 long：Scaffold 已计入安全区；消费后再补键盘差值，避免输入时把可用高度扣两次。
        // 作者 long：Flutter空态以整窗而不是扣除浮动标题栏后的区域对齐；普通编辑正文继续避让标题和系统安全区。
        val bodyPadding = if (bodyBehindToolbar) PaddingValues(0.dp) else padding
        Column(Modifier.fillMaxSize().padding(bodyPadding).consumeWindowInsets(padding).imePadding().padding(contentPadding)) {
            Box(Modifier.weight(1f).fillMaxWidth()) { text() }
            if (dismissButton != null) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.End) { dismissButton() }
            // 作者 long：输入停靠当前Dialog的可用下沿，安全区/IME只由本层消费，长列表不能把搜索推走。
            if (bottomBar != null) Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp)) { bottomBar() }
        }
    }
}

@Composable
internal fun ProfileEditorSearchFocus(state: ProfileEditorSearchState?, requester: FocusRequester) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    if (state != null) LaunchedEffect(state.expanded) {
        if (state.expanded) requester.requestFocus()
        else {
            focus.clearFocus(force = true)
            keyboard?.hide()
        }
    }
}

@Composable
internal fun ProfileEditorSearchInput(state: ProfileEditorSearchState, requester: FocusRequester, modifier: Modifier = Modifier) {
    val keyboard = LocalSoftwareKeyboardController.current
    Surface(modifier, shape = AppSuperellipseShape(22.dp), color = dashboardCardColor()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            BasicTextField(state.query, { state.onQueryChange(it.take(256)) }, Modifier.weight(1f).fillMaxHeight()
                .focusRequester(requester).testTag("profile_top_search_input"), singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) {
                    if (state.query.isEmpty()) Text(state.placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    inner()
                } })
            if (state.query.isNotEmpty()) IconButton(onClick = { state.onQueryChange("") },
                modifier = Modifier.size(40.dp).testTag("profile_top_search_clear")) {
                Icon(Icons.Outlined.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun ProfileEditorSearchToggle(state: ProfileEditorSearchState, surface: Boolean = false) {
    IconButton(onClick = {
        if (state.expanded) {
            state.onQueryChange("")
            state.onExpandedChange(false)
        } else state.onExpandedChange(true)
    }, modifier = (if (surface) Modifier.padding(end = 8.dp).size(44.dp).background(dashboardCardColor(), CircleShape) else Modifier).testTag(if (state.expanded) "profile_top_search_close" else "profile_top_search_open")) {
        Icon(if (state.expanded) Icons.Outlined.Close else Icons.Outlined.Search, null)
    }
}

@Composable
internal fun ProfileFormSection(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    spacing: androidx.compose.ui.unit.Dp = 12.dp,
    color: androidx.compose.ui.graphics.Color = dashboardCardColor(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier.fillMaxWidth(), shape = AppSuperellipseShape(24.dp), color = color) {
        Column(Modifier.padding(contentPadding), verticalArrangement = Arrangement.spacedBy(spacing), content = content)
    }
}

/** 作者 long：结构化选项沿用Flutter同行标签/值，标签最多占半行，右侧输入留给真实内容；分组间距不混入行内。 */
@Composable
internal fun ProfileFormRow(title: String, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null,
    content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        leading?.invoke()
        Text(title, maxLines = 2, style = MaterialTheme.typography.bodyLarge,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.layout { measurable, constraints ->
                // 作者 long：标题限宽直接用当前剩余约束计算，避免每个输入行通过BoxWithConstraints在首窗测量中二次组合。
                val maxTitleWidth = if (constraints.maxWidth == Constraints.Infinity) Constraints.Infinity
                    else ((constraints.maxWidth - 16.dp.roundToPx()).coerceAtLeast(0) / 2)
                        .coerceAtLeast(constraints.minWidth)
                val placeable = measurable.measure(constraints.copy(maxWidth = maxTitleWidth))
                layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
            })
        Spacer(Modifier.width(16.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End, content = content)
    }
}

/** 作者 long：添加来源跟随实际点击控件定位；空态按钮和顶栏按钮复用同一菜单，不覆盖整页。 */
@Composable
internal fun ProfileSourceMenu(
    anchor: IntRect?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onQr: () -> Unit,
    onFile: () -> Unit,
    onRemote: () -> Unit,
    onCustom: () -> Unit,
    source: AppMenuSource? = null,
) {
    AppDropdownMenu(expanded = true, onDismissRequest = onDismiss, anchor = anchor, source = source,
        actionCloseDurationMillis = 250,
        modifier = Modifier.testTag("profile_add_source_menu")) {
        menuTraceComposable("kclash/menu/source/qr-compose") {
            // 作者 long：首行包含首次字形解析和文字初始化，独立诊断分开圈定，不能把整行差值直接归因图标。
            AppDropdownMenuItem(text = { menuTraceComposable("kclash/menu/source/qr-text-compose") { Text(tr("扫描二维码导入")) } }, leadingIcon = {
                val glyph = menuTrace("kclash/menu/source/qr-glyph-resolve") { AppGlyphs.qrCode }
                menuTraceComposable("kclash/menu/source/qr-icon-compose") { AppGlyphIcon(glyph) }
            },
                onClick = onQr, enabled = !busy, modifier = Modifier.testTag("profile_add_source_qr")
                    .menuTraceMeasure("kclash/menu/source/qr").menuTraceDraw("kclash/menu/source/qr-draw"))
        }
        menuTraceComposable("kclash/menu/source/file-compose") {
            AppDropdownMenuItem(text = { menuTraceComposable("kclash/menu/source/file-text-compose") { Text(tr("从文件导入 YAML")) } }, leadingIcon = {
                val glyph = menuTrace("kclash/menu/source/file-glyph-resolve") { AppGlyphs.profiles }
                menuTraceComposable("kclash/menu/source/file-icon-compose") { AppGlyphIcon(glyph) }
            },
                onClick = onFile, enabled = !busy, modifier = Modifier.testTag("profile_add_source_file")
                    .menuTraceMeasure("kclash/menu/source/file").menuTraceDraw("kclash/menu/source/file-draw"))
        }
        menuTraceComposable("kclash/menu/source/remote-compose") {
            AppDropdownMenuItem(text = { menuTraceComposable("kclash/menu/source/remote-text-compose") { Text(tr("添加订阅链接")) } }, leadingIcon = {
                val glyph = menuTrace("kclash/menu/source/remote-glyph-resolve") { AppGlyphs.link }
                menuTraceComposable("kclash/menu/source/remote-icon-compose") { AppGlyphIcon(glyph) }
            },
                onClick = onRemote, enabled = !busy, modifier = Modifier.testTag("profile_add_source_remote")
                    .menuTraceMeasure("kclash/menu/source/remote").menuTraceDraw("kclash/menu/source/remote-draw"))
        }
        menuTraceComposable("kclash/menu/source/divider-compose") {
            HorizontalDivider(Modifier.padding(vertical = 8.dp)
                .menuTraceMeasure("kclash/menu/source/divider").menuTraceDraw("kclash/menu/source/divider-draw"),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = .14f))
        }
        menuTraceComposable("kclash/menu/source/custom-compose") {
            AppDropdownMenuItem(text = { menuTraceComposable("kclash/menu/source/custom-text-compose") { Text(tr("创建自定义配置")) } }, leadingIcon = {
                val glyph = menuTrace("kclash/menu/source/custom-glyph-resolve") { AppGlyphs.edit }
                menuTraceComposable("kclash/menu/source/custom-icon-compose") { AppGlyphIcon(glyph) }
            },
                onClick = onCustom, enabled = !busy, modifier = Modifier.testTag("profile_add_source_custom")
                    .menuTraceMeasure("kclash/menu/source/custom").menuTraceDraw("kclash/menu/source/custom-draw"))
        }
    }
}

@Composable
internal fun ProfileSectionRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    icon: ImageVector,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 作者 long：独立列表宿主可只提供覆盖导航回调；正式入口通过 ProfileExtensionRoute 挂载持久化扩展页。 */
@Composable
internal fun ProfileExtensionPage(
    label: String,
    canMutate: Boolean,
    onDismiss: () -> Unit,
    onDns: () -> Unit,
    onProviders: () -> Unit,
    onScript: () -> Unit,
) {
    ProfileEditorPage(onDismissRequest = onDismiss, title = { Text(tr("扩展")) }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
            Surface(shape = AppSuperellipseShape(24.dp), color = dashboardCardColor()) {
                Column {
                    ProfileSectionRow("DNS", modifier = Modifier.testTag("profile_extension_dns"),
                        detail = tr("覆盖当前配置的 DNS 设置"), icon = Icons.Outlined.Dns, enabled = canMutate, onClick = onDns)
                    ProfileSectionRow("Provider", modifier = Modifier.testTag("profile_extension_providers"),
                        detail = tr("代理和规则资源"), icon = Icons.Outlined.Cloud, enabled = canMutate, onClick = onProviders)
                    ProfileSectionRow(tr("脚本"), modifier = Modifier.testTag("profile_extension_script"),
                        detail = tr("选择绑定的 JavaScript"), icon = Icons.Outlined.Code, enabled = canMutate, onClick = onScript)
                }
            }
        }
    })
}
