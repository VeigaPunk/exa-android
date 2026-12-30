package com.exaapk.app.ui.auth

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.exaapk.app.AppContainer
import com.exaapk.app.core.AuthRepository
import com.exaapk.app.core.ExaException
import com.exaapk.app.core.ThemeMode
import com.exaapk.app.data.auth.AuthRepositoryImpl
import com.exaapk.app.data.auth.RedirectState
import com.exaapk.app.data.auth.openInBrowser
import com.exaapk.app.ui.components.ErrorNotice
import com.exaapk.app.ui.components.ExaWordmark
import com.exaapk.app.ui.theme.ExaTheme
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private const val API_KEYS_URL = "https://dashboard.exa.ai/api-keys"

/** Which sign-in is running; drives the spinner placement and disables the other routes. */
internal enum class SignInMethod { GOOGLE, EMAIL, API_KEY }

internal class SignInViewModel(private val auth: AuthRepository) : ViewModel() {
    var busy by mutableStateOf<SignInMethod?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var keyError by mutableStateOf<String?>(null)
        private set
    var keySheetOpen by mutableStateOf(false)
        private set

    /**
     * The key typed in the sheet. Held here so it outlives rotation, and deliberately not in
     * saved instance state: a secret must not be written to the Bundle. Process death clears it.
     */
    var key by mutableStateOf("")
        private set

    /** Progress of a redirect that arrived with no sign-in call waiting (app restarted mid sign-in). */
    val redirect: StateFlow<RedirectState> =
        (auth as? AuthRepositoryImpl)?.redirectState ?: MutableStateFlow(RedirectState.Idle)

    fun signInWithExa(activity: Activity, method: SignInMethod) {
        if (busy != null) return
        busy = method
        error = null
        (auth as? AuthRepositoryImpl)?.dismissRedirectFailure()
        // Weak: this coroutine waits out the whole browser round trip and must not keep an
        // activity that a rotation has destroyed meanwhile. It starts at once, while it is alive.
        val launcher = WeakReference(activity)
        viewModelScope.launch {
            try {
                auth.signInWithExaAccount(launcher.get() ?: return@launch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ExaException) {
                if (e.kind != ExaException.Kind.CANCELLED) error = e.message
            } finally {
                busy = null
            }
        }
    }

    fun openKeySheet() {
        keyError = null
        keySheetOpen = true
    }

    fun closeKeySheet() {
        if (busy == SignInMethod.API_KEY) return
        keySheetOpen = false
        key = ""
    }

    fun onKeyChange(value: String) {
        key = value
        keyError = null
    }

    fun signInWithKey() {
        if (busy != null) return
        if (key.isBlank()) {
            keyError = "Enter your Exa API key."
            return
        }
        busy = SignInMethod.API_KEY
        keyError = null
        // A failed account sign-in is stale once another route is tried; the activity-scoped
        // ViewModel would otherwise show it again after the next sign-out.
        error = null
        (auth as? AuthRepositoryImpl)?.dismissRedirectFailure()
        viewModelScope.launch {
            try {
                auth.signInWithApiKey(key)
                keySheetOpen = false
                key = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: ExaException) {
                keyError = e.message
            } finally {
                busy = null
            }
        }
    }

    fun dismissError() {
        error = null
        (auth as? AuthRepositoryImpl)?.dismissRedirectFailure()
    }
}

/**
 * The first screen a new user sees: Exa wordmark and value line, then the two Exa account routes
 * (both open Exa's sign-in page in a Custom Tab) and the API-key route in a bottom sheet.
 * Edge-to-edge; scrolls on small screens.
 */
@Composable
fun SignInScreen(container: AppContainer) {
    val vm = viewModel { SignInViewModel(container.auth) }
    val activity = LocalActivity.current
    val redirect by vm.redirect.collectAsStateWithLifecycle()

    val finishing = redirect is RedirectState.InProgress
    SignInContent(
        busy = vm.busy,
        finishingSignIn = finishing,
        error = vm.error ?: (redirect as? RedirectState.Failed)?.message,
        onGoogle = { activity?.let { vm.signInWithExa(it, SignInMethod.GOOGLE) } },
        onEmail = { activity?.let { vm.signInWithExa(it, SignInMethod.EMAIL) } },
        onApiKey = vm::openKeySheet,
        onDismissError = vm::dismissError,
    )

    if (vm.keySheetOpen) {
        ApiKeySheet(
            key = vm.key,
            busy = vm.busy == SignInMethod.API_KEY,
            error = vm.keyError,
            onKeyChange = vm::onKeyChange,
            onSubmit = vm::signInWithKey,
            onDismiss = vm::closeKeySheet,
        )
    }
}

@Composable
internal fun SignInContent(
    busy: SignInMethod?,
    finishingSignIn: Boolean,
    error: String?,
    onGoogle: () -> Unit,
    onEmail: () -> Unit,
    onApiKey: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = ExaTheme.colors
    val enabled = busy == null && !finishingSignIn
    // Keep the last message on screen while the notice fades out.
    var shownError by remember { mutableStateOf(error) }
    if (error != null) shownError = error
    // Insets outside the scroll, so scrolled content stops at the system bars instead of passing under them.
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Spacer(Modifier.height(24.dp))

            Column(
                Modifier.padding(vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ExaWordmark(height = 52.dp)
                Spacer(Modifier.height(20.dp))
                Text(
                    "Ask anything. Get answers built from the best of the web.",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 300.dp),
                )
            }

            Column(
                Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AnimatedVisibility(visible = error != null, enter = fadeIn(), exit = fadeOut()) {
                    ErrorNotice(
                        message = shownError.orEmpty(),
                        modifier = Modifier.padding(bottom = 16.dp),
                        actionLabel = "Dismiss",
                        onAction = onDismissError,
                    )
                }

                PillButton(
                    label = "Continue with Google",
                    onClick = onGoogle,
                    enabled = enabled,
                    loading = busy == SignInMethod.GOOGLE,
                    filled = true,
                    leading = {
                        Icon(Icons.Outlined.AccountCircle, contentDescription = null, Modifier.size(20.dp))
                    },
                )
                Spacer(Modifier.height(12.dp))
                PillButton(
                    label = "Continue with email",
                    onClick = onEmail,
                    enabled = enabled,
                    loading = busy == SignInMethod.EMAIL,
                    filled = false,
                    leading = { Icon(Icons.Outlined.MailOutline, contentDescription = null, Modifier.size(20.dp)) },
                )

                Spacer(Modifier.height(14.dp))
                if (finishingSignIn) {
                    Row(
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = colors.textMuted, strokeWidth = 2.dp)
                        Text("Finishing sign-in…", style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                    }
                } else {
                    Text(
                        "Both open Exa's sign-in page, where you can also create a free account.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSubtle,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }

                Row(
                    Modifier.padding(vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HorizontalDivider(Modifier.weight(1f), thickness = Dp.Hairline, color = colors.border)
                    Text(
                        "or",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSubtle,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    HorizontalDivider(Modifier.weight(1f), thickness = Dp.Hairline, color = colors.border)
                }

                TextButton(
                    onClick = onApiKey,
                    enabled = enabled,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    if (busy == SignInMethod.API_KEY) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = colors.textPrimary, strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.Key, contentDescription = null, Modifier.size(18.dp), tint = colors.textPrimary)
                    }
                    Spacer(Modifier.size(8.dp))
                    Text("Use an Exa API key", style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
                }
            }
        }
    }
}

/** Full-width pill, 52dp unless large text needs more: [filled] is the inverse (text-colour) primary, otherwise a quiet outlined secondary. */
@Composable
private fun PillButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    loading: Boolean,
    filled: Boolean,
    leading: @Composable () -> Unit,
) {
    val colors = ExaTheme.colors
    val content: @Composable () -> Unit = {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            if (loading) {
                CircularProgressIndicator(
                    Modifier.size(18.dp),
                    color = if (filled) colors.background else colors.textPrimary,
                    strokeWidth = 2.dp,
                )
            } else {
                leading()
            }
        }
        Spacer(Modifier.size(12.dp))
        Text(label, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
    }
    val modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    if (filled) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.textPrimary,
                contentColor = colors.background,
                // Keep the button legible while another route runs; only the alpha drops.
                disabledContainerColor = colors.textPrimary.copy(alpha = 0.55f),
                disabledContentColor = colors.background,
            ),
        ) { content() }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier,
            shape = CircleShape,
            border = BorderStroke(1.dp, if (enabled) colors.borderStrong else colors.border),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = colors.surfaceRaised,
                contentColor = colors.textPrimary,
                disabledContainerColor = colors.surfaceRaised,
                disabledContentColor = colors.textMuted.copy(alpha = 0.55f),
            ),
        ) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApiKeySheet(
    key: String,
    busy: Boolean,
    error: String?,
    onKeyChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val currentBusy by rememberUpdatedState(busy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        // The key check cannot be abandoned half-way; the sheet stays until it finishes.
        confirmValueChange = { it != SheetValue.Hidden || !currentBusy },
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ExaTheme.colors.surfaceRaised,
        sheetGesturesEnabled = !busy,
    ) {
        // Above a landscape keyboard the sheet has room for little more than Continue; its bottom
        // margin would keep Continue from ever scrolling fully into view, so it goes there.
        BoxWithConstraints {
            ApiKeySheetContent(
                key = key,
                busy = busy,
                error = error,
                onKeyChange = onKeyChange,
                onSubmit = onSubmit,
                autoFocus = true,
                bottomMargin = if (maxHeight < 96.dp) 0.dp else 24.dp,
            )
        }
    }
}

@Composable
internal fun ApiKeySheetContent(
    key: String,
    busy: Boolean,
    error: String?,
    onKeyChange: (String) -> Unit,
    onSubmit: () -> Unit,
    autoFocus: Boolean,
    bottomMargin: Dp = 24.dp,
) {
    val colors = ExaTheme.colors
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var visible by rememberSaveable { mutableStateOf(false) }
    var linkError by remember { mutableStateOf<String?>(null) }

    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }

    // Scrolls so the field and Continue stay reachable above a landscape keyboard.
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 24.dp)
            .padding(bottom = bottomMargin),
    ) {
        Text("Use an Exa API key", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
        Spacer(Modifier.height(8.dp))
        Text(
            "Answers stream from api.exa.ai and use this key's credits. The key is stored encrypted on this device.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textMuted,
        )
        Spacer(Modifier.height(20.dp))

        OutlinedTextField(
            value = key,
            onValueChange = onKeyChange,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            enabled = !busy,
            label = { Text("API key") },
            placeholder = { Text("Paste your key") },
            singleLine = true,
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onSubmit() }),
            shape = MaterialTheme.shapes.medium,
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = colors.borderStrong,
                focusedBorderColor = colors.accent,
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
            ),
            trailingIcon = {
                Row {
                    if (key.isEmpty()) {
                        IconButton(
                            onClick = {
                                scope.launch {
                                    val pasted = clipboard.getClipEntry()?.clipData
                                        ?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                                    if (!pasted.isNullOrEmpty()) onKeyChange(pasted)
                                }
                            },
                            enabled = !busy,
                        ) {
                            Icon(Icons.Outlined.ContentPaste, contentDescription = "Paste", tint = colors.textMuted)
                        }
                    }
                    IconButton(onClick = { visible = !visible }) {
                        Icon(
                            if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (visible) "Hide key" else "Show key",
                            tint = colors.textMuted,
                        )
                    }
                }
            },
        )

        TextButton(
            onClick = {
                linkError = if (openInBrowser(context, API_KEYS_URL)) null else "No browser is available to open dashboard.exa.ai."
            },
            contentPadding = PaddingValues(horizontal = 4.dp),
        ) {
            Text("Get a key", style = MaterialTheme.typography.labelLarge, color = colors.accent)
            Spacer(Modifier.size(6.dp))
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, Modifier.size(16.dp), tint = colors.accent)
        }
        linkError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.danger) }

        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onSubmit,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = CircleShape,
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), color = colors.onAccent, strokeWidth = 2.dp)
                Spacer(Modifier.size(10.dp))
                Text("Checking key…", style = MaterialTheme.typography.titleSmall)
            } else {
                Text("Continue", style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

@Preview(name = "Sign in · light", widthDp = 393, heightDp = 852)
@Composable
private fun SignInLightPreview() {
    ExaTheme(ThemeMode.LIGHT) {
        Surface(color = MaterialTheme.colorScheme.background) {
            SignInContent(busy = null, finishingSignIn = false, error = null, onGoogle = {}, onEmail = {}, onApiKey = {}, onDismissError = {})
        }
    }
}

@Preview(name = "Sign in · dark, in flight", widthDp = 393, heightDp = 852)
@Composable
private fun SignInDarkPreview() {
    ExaTheme(ThemeMode.DARK) {
        Surface(color = MaterialTheme.colorScheme.background) {
            SignInContent(
                busy = SignInMethod.GOOGLE,
                finishingSignIn = false,
                error = null,
                onGoogle = {},
                onEmail = {},
                onApiKey = {},
                onDismissError = {},
            )
        }
    }
}

@Preview(name = "Sign in · small, error", widthDp = 320, heightDp = 568)
@Composable
private fun SignInSmallPreview() {
    ExaTheme(ThemeMode.LIGHT) {
        Surface(color = MaterialTheme.colorScheme.background) {
            SignInContent(
                busy = null,
                finishingSignIn = false,
                error = "Couldn't reach Exa. Check your connection and try again.",
                onGoogle = {},
                onEmail = {},
                onApiKey = {},
                onDismissError = {},
            )
        }
    }
}

@Preview(name = "API key sheet · dark", widthDp = 393)
@Composable
private fun ApiKeySheetPreview() {
    ExaTheme(ThemeMode.DARK) {
        Surface(color = ExaTheme.colors.surfaceRaised) {
            ApiKeySheetContent(
                key = "example-preview-key-not-real",
                busy = false,
                error = "Exa didn't accept that API key. Check it at dashboard.exa.ai/api-keys.",
                onKeyChange = {},
                onSubmit = {},
                autoFocus = false,
            )
        }
    }
}
