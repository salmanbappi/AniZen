package eu.kanade.presentation.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.rounded.Search
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.Pill
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.clearFocusOnSoftKeyboardHide
import tachiyomi.presentation.core.util.runOnEnterKeyPressed
import tachiyomi.presentation.core.util.secondaryItemAlpha

const val SEARCH_DEBOUNCE_MILLIS = 250L

@Composable
fun AppBar(
    title: String?,

    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
    // Text
    subtitle: String? = null,
    // Up button
    navigateUp: (() -> Unit)? = null,
    navigationIcon: ImageVector? = null,
    // Menu
    actions: @Composable RowScope.() -> Unit = {},
    // Action mode
    actionModeCounter: Int = 0,
    onCancelActionMode: () -> Unit = {},
    actionModeActions: @Composable RowScope.() -> Unit = {},

    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    val isActionMode = actionModeCounter > 0

    AppBar(
        modifier = modifier,
        backgroundColor = backgroundColor,
        titleContent = {
            if (isActionMode) {
                AppBarTitle(actionModeCounter.toString())
            } else {
                AppBarTitle(title, subtitle = subtitle)
            }
        },
        navigateUp = navigateUp,
        navigationIcon = navigationIcon,
        actions = {
            if (isActionMode) {
                actionModeActions()
            } else {
                actions()
            }
        },
        isActionMode = isActionMode,
        onCancelActionMode = onCancelActionMode,
        scrollBehavior = scrollBehavior,
    )
}

@Composable
fun AppBar(
    // Title
    titleContent: @Composable () -> Unit,

    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
    // Up button
    navigateUp: (() -> Unit)? = null,
    navigationIcon: ImageVector? = null,
    // Menu
    actions: @Composable RowScope.() -> Unit = {},
    // Action mode
    isActionMode: Boolean = false,
    onCancelActionMode: () -> Unit = {},

    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    Column(
        modifier = modifier,
    ) {
        TopAppBar(
            navigationIcon = {
                if (isActionMode) {
                    IconButton(onClick = onCancelActionMode) {
                        Icon(
                            // ANZ -->
                            imageVector = MaterialSymbols.Rounded.Close,
                            // ANZ <--
                            contentDescription = stringResource(MR.strings.action_cancel),
                        )
                    }
                } else if (navigateUp != null) {
                    IconButton(onClick = navigateUp) {
                        UpIcon(navigationIcon = navigationIcon)
                    }
                }
            },
            title = titleContent,
            actions = actions,
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = backgroundColor ?: MaterialTheme.colorScheme.surfaceColorAtElevation(
                    elevation = if (isActionMode) 3.dp else 0.dp,
                ),
            ),
            scrollBehavior = scrollBehavior,
        )
    }
}

// ANZ -->
class OverflowJumpState(
    private val scope: CoroutineScope,
    private val offsetDp: Animatable<Float, AnimationVector1D>,
) {
    fun trigger() {
        scope.launch {
            offsetDp.snapTo(0f)
            offsetDp.animateTo(
                targetValue = -6f,
                animationSpec = tween(durationMillis = 90),
            )
            offsetDp.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            )
        }
    }

    fun modifier(): Modifier = Modifier.graphicsLayer {
        translationY = offsetDp.value.dp.toPx()
    }
}

@Composable
fun rememberOverflowJumpState(): OverflowJumpState {
    val scope = rememberCoroutineScope()
    val offsetDp = remember { Animatable(0f) }
    return remember(scope, offsetDp) { OverflowJumpState(scope, offsetDp) }
}
// ANZ <--

@Composable
fun AppBarTitle(
    title: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    count: Int = 0,
) {
    if (count > 0) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title!!,
                maxLines = 1,
                modifier = Modifier.weight(1f, false),
                overflow = TextOverflow.Ellipsis,
            )
            val pillAlpha = if (isSystemInDarkTheme()) 0.12f else 0.08f
            Pill(
                text = "$count",
                modifier = Modifier.padding(start = 4.dp),
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = pillAlpha),
                fontSize = 14.sp,
            )
        }
    } else {
        Column(modifier = modifier) {
            title?.let {
                Text(
                    text = it,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.basicMarquee(
                        repeatDelayMillis = 2_000,
                    ),
                )
            }
        }
    }
}

@Composable
fun AppBarActions(
    actions: ImmutableList<AppBar.AppBarAction>,
) {
    var showMenu by remember { mutableStateOf(false) }

    actions.filterIsInstance<AppBar.Action>().forEach {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = {
                PlainTooltip {
                    Text(it.title)
                }
            },
            state = rememberTooltipState(),
        ) {
            IconButton(
                onClick = it.onClick,
                enabled = it.enabled,
            ) {
                if (it.iconContent != null) {
                    it.iconContent.invoke()
                } else if (it.icon != null) {
                    Icon(
                        imageVector = it.icon,
                        tint = it.iconTint ?: LocalContentColor.current,
                        contentDescription = it.title,
                    )
                }
            }
        }
    }

    // ANZ -->
    val overflowActions = actions.filter { it is AppBar.OverflowAction || it is AppBar.OverflowSeparator }
    val overflowJump = rememberOverflowJumpState()
    // ANZ <--
    if (overflowActions.isNotEmpty()) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = {
                PlainTooltip {
                    Text(stringResource(MR.strings.action_menu_overflow_description))
                }
            },
            state = rememberTooltipState(),
        ) {
            IconButton(
                // ANZ -->
                onClick = {
                    showMenu = !showMenu
                    overflowJump.trigger()
                },
                // ANZ <--
            ) {
                Icon(
                    // ANZ -->
                    MaterialSymbols.Rounded.MoreVert,
                    modifier = overflowJump.modifier(),
                    // ANZ <--
                    contentDescription = stringResource(MR.strings.action_menu_overflow_description),
                )
            }
        }

        DropdownMenu(
            expanded = showMenu,
            // ANZ -->
            shape = RoundedCornerShape(14.dp),
            // ANZ <--
            onDismissRequest = { showMenu = false },
        ) {
            // ANZ -->
            overflowActions.forEach { action ->
                when (action) {
                    is AppBar.OverflowAction -> {
                        DropdownMenuItem(
                            onClick = {
                                action.onClick()
                                showMenu = false
                            },
                            leadingIcon = action.icon?.let { icon ->
                                {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                    )
                                }
                            },
                            text = { Text(action.title, fontWeight = FontWeight.Normal) },
                        )
                    }
                    AppBar.OverflowSeparator -> {
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 10.dp))
                    }
                    else -> Unit
                }
            }
            // ANZ <--
        }
    }
}

/**
 * @param searchEnabled Set to false if you don't want to show search action.
 * @param searchQuery If null, use normal toolbar.
 * @param placeholderText If null, [MR.strings.action_search_hint] is used.
 */
@Composable
fun SearchToolbar(
    searchQuery: String?,
    onChangeSearchQuery: (String?) -> Unit,
    modifier: Modifier = Modifier,
    titleContent: @Composable () -> Unit = {},
    navigateUp: (() -> Unit)? = null,
    searchEnabled: Boolean = true,
    placeholderText: String? = null,
    onSearch: (String) -> Unit = {},
    onClickCloseSearch: () -> Unit = { onChangeSearchQuery(null) },
    actions: @Composable RowScope.() -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val focusRequester = remember { FocusRequester() }

    AppBar(
        modifier = modifier,
        titleContent = {
            if (searchQuery == null) return@AppBar titleContent()

            val keyboardController = LocalSoftwareKeyboardController.current
            val focusManager = LocalFocusManager.current

            val searchAndClearFocus: () -> Unit = f@{
                focusManager.clearFocus()
                keyboardController?.hide()
                if (searchQuery.isBlank()) return@f
                onSearch(searchQuery)
            }

            val requestKeyboard = rememberSaveable { mutableStateOf(searchQuery.isEmpty()) }
            LaunchedEffect(focusRequester) {
                if (requestKeyboard.value) {
                    focusRequester.requestFocus()
                    requestKeyboard.value = false
                }
            }

            // On Android < P, clearing focus in touch mode makes the framework immediately
            // hand focus back to the first focusable node in the hierarchy. Buttons are not
            // focusable in touch mode, so that node is the search text field, which reopens
            // the keyboard right after every dismissal and can never be closed (#72).
            // Give that bounced focus a harmless place to land instead.
            Box(modifier = Modifier.size(1.dp).focusable())

            BasicTextField(
                value = searchQuery,
                onValueChange = onChangeSearchQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .runOnEnterKeyPressed(action = searchAndClearFocus)
                    .clearFocusOnSoftKeyboardHide(),
                textStyle = MaterialTheme.typography.titleMedium.copy(
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.Normal,
                    fontSize = 18.sp,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { searchAndClearFocus() }),
                singleLine = true,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.onBackground),
                visualTransformation = visualTransformation,
                interactionSource = interactionSource,
                decorationBox = { innerTextField ->
                    TextFieldDefaults.DecorationBox(
                        value = searchQuery,
                        innerTextField = innerTextField,
                        enabled = true,
                        singleLine = true,
                        visualTransformation = visualTransformation,
                        interactionSource = interactionSource,
                        placeholder = {
                            Text(
                                modifier = Modifier.secondaryItemAlpha(),
                                text = placeholderText ?: stringResource(MR.strings.action_search_hint),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Normal,
                                ),
                            )
                        },
                        container = {},
                        contentPadding = PaddingValues(0.dp),
                    )
                },
            )
        },
        navigateUp = if (searchQuery != null) onClickCloseSearch else navigateUp,
        actions = {
            if (searchQuery == null) {
                if (searchEnabled) {
                    IconButton(onClick = { onChangeSearchQuery("") }) {
                        Icon(
                            // ANZ -->
                            MaterialSymbols.Rounded.Search,
                            // ANZ <--
                            contentDescription = stringResource(MR.strings.action_search),
                        )
                    }
                }
            } else if (searchQuery.isNotEmpty()) {
                IconButton(
                    onClick = {
                        onChangeSearchQuery("")
                        focusRequester.requestFocus()
                    },
                ) {
                    Icon(
                        // ANZ -->
                        MaterialSymbols.Rounded.Close,
                        // ANZ <--
                        contentDescription = stringResource(MR.strings.action_reset),
                    )
                }
            }
            actions()
        },
        isActionMode = false,
        scrollBehavior = scrollBehavior,
    )
}

@Composable
fun UpIcon(
    navigationIcon: ImageVector? = null,
) {
    // ANZ -->
    val icon = navigationIcon ?: MaterialSymbols.AutoMirroredRounded.ArrowBack
    // ANZ <--
    Icon(
        imageVector = icon,
        contentDescription = stringResource(MR.strings.action_webview_back),
    )
}

@Composable
fun NsfwIcon(
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
) {
    Box(
        modifier = modifier
            .border(
                width = 2.dp,
                color = color,
                shape = RoundedCornerShape(6.dp),
            )
            .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "18+",
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.SansSerif,
            lineHeight = 12.sp,
        )
    }
}

sealed interface AppBar {
    sealed interface AppBarAction

    data class Action(
        val title: String,
        val icon: ImageVector? = null,
        val iconTint: Color? = null,
        val onClick: () -> Unit,
        val enabled: Boolean = true,
        val iconContent: (@Composable () -> Unit)? = null,
    ) : AppBarAction

    data class OverflowAction(
        val title: String,
        val onClick: () -> Unit,
        // ANZ -->
        val icon: ImageVector? = null,
        // ANZ <--
    ) : AppBarAction

    // ANZ -->
    data object OverflowSeparator : AppBarAction
    // ANZ <--
}
