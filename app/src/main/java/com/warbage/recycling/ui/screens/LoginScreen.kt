package com.warbage.recycling.ui.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Factory
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.warbage.recycling.auth.AuthManager
import com.warbage.recycling.auth.EmailNotVerifiedException
import com.warbage.recycling.data.WarbageDatabase
import com.warbage.recycling.data.entity.UserEntity
import com.warbage.recycling.data.repository.RecyclerRepository
import com.warbage.recycling.ui.glass.GlassCard
import com.warbage.recycling.ui.glass.GlassTextField
import com.warbage.recycling.ui.glass.liquidGlass
import com.warbage.recycling.ui.theme.CyanBright
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
    database: WarbageDatabase,
    authManager: AuthManager,
    onLoginSuccess: (UserEntity) -> Unit,
    onNavigateToSignup: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isPasswordVisible by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var showForgotPasswordDialog by remember { mutableStateOf(false) }
    var forgotPasswordEmail by remember { mutableStateOf("") }
    var isSendingResetEmail by remember { mutableStateOf(false) }

    var showEmailNotVerifiedDialog by remember { mutableStateOf(false) }
    var unverifiedEmailAddress by remember { mutableStateOf("") }

    var showGoogleRecyclerDialog by remember { mutableStateOf(false) }
    var pendingGoogleUser by remember { mutableStateOf<UserEntity?>(null) }
    var hasNavigated by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        authManager.currentDbUser.collect { user ->
            if (user != null && !hasNavigated) {
                authManager.restoreNetworkSession(user)
                if (user.role.equals("admin", ignoreCase = true) && !authManager.hasValidAdminSession(user)) {
                    return@collect
                }
                if (user.role.lowercase() == "recycler") {
                    var recycler = database.recyclerDao().getRecyclerByNameOnce(user.displayName)
                    if (recycler == null) {
                        RecyclerRepository(database.recyclerDao()).syncWithBackend()
                        recycler = database.recyclerDao().getRecyclerByNameOnce(user.displayName)
                    }
                    if (recycler == null) {
                        pendingGoogleUser = user
                        showGoogleRecyclerDialog = true
                    } else {
                        hasNavigated = true
                        onLoginSuccess(user)
                    }
                } else {
                    hasNavigated = true
                    onLoginSuccess(user)
                }
            }
        }
    }

    val submitLogin: () -> Unit = {
        if (email.isBlank() || password.isBlank()) {
            errorMessage = "Please enter both email and password."
        } else {
            focusManager.clearFocus()
            isLoading = true
            errorMessage = null
            scope.launch {
                val trimmedEmail = email.trim().lowercase()
                if (trimmedEmail == "admin" || trimmedEmail == "admin@warbage.eco") {
                    val result = authManager.loginAsAdmin(trimmedEmail, password)
                    isLoading = false
                    result.onSuccess {
                        if (!hasNavigated) {
                            hasNavigated = true
                            onLoginSuccess(it)
                        }
                    }.onFailure {
                        errorMessage = it.localizedMessage ?: "Invalid administrator credentials."
                    }
                } else if (trimmedEmail.contains("demo.collector")) {
                    val result = authManager.signInAsDemoUser("collector")
                    isLoading = false
                    result.onSuccess { onLoginSuccess(it) }
                } else if (trimmedEmail.contains("demo.recycler")) {
                    val result = authManager.signInAsDemoUser("recycler")
                    isLoading = false
                    result.onSuccess { onLoginSuccess(it) }
                } else {
                    val result = authManager.loginWithEmail(email.trim(), password)
                    isLoading = false
                    result.onSuccess { user ->
                        onLoginSuccess(user)
                    }.onFailure { error ->
                        if (error is EmailNotVerifiedException) {
                            unverifiedEmailAddress = error.email
                            showEmailNotVerifiedDialog = true
                        } else {
                            errorMessage = error.localizedMessage ?: "Sign in failed. Check credentials."
                        }
                    }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AuthBrandHeader(
                title = "Welcome back",
                subtitle = "Sign in to continue recycling e-waste"
            )

            Spacer(modifier = Modifier.height(24.dp))

            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                borderAlpha = 0.42f,
                elevation = 6.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AuthErrorBanner(errorMessage = errorMessage)

                    AuthEmailField(
                        value = email,
                        onValueChange = {
                            email = it
                            errorMessage = null
                        },
                        imeAction = ImeAction.Next,
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        )
                    )

                    AuthPasswordField(
                        value = password,
                        onValueChange = {
                            password = it
                            errorMessage = null
                        },
                        isPasswordVisible = isPasswordVisible,
                        onTogglePasswordVisibility = { isPasswordVisible = !isPasswordVisible },
                        imeAction = ImeAction.Done,
                        keyboardActions = KeyboardActions(onDone = { submitLogin() })
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Text(
                            text = "Forgot password?",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    forgotPasswordEmail = email
                                    showForgotPasswordDialog = true
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }

                    AuthPrimaryButton(
                        text = "Sign In",
                        onClick = submitLogin,
                        enabled = !isLoading,
                        isLoading = isLoading
                    )

                    AuthOrDivider()

                    GoogleAuthButton(
                        text = "Continue with Google",
                        enabled = !isLoading,
                        onClick = {
                            focusManager.clearFocus()
                            isLoading = true
                            errorMessage = null
                            scope.launch {
                                val result = authManager.signInWithGoogle(context)
                                isLoading = false
                                result.onSuccess { user ->
                                    if (user.role.lowercase() == "recycler") {
                                        var recycler = database.recyclerDao().getRecyclerByNameOnce(user.displayName)
                                        if (recycler == null) {
                                            RecyclerRepository(database.recyclerDao()).syncWithBackend()
                                            recycler = database.recyclerDao().getRecyclerByNameOnce(user.displayName)
                                        }
                                        if (recycler == null) {
                                            pendingGoogleUser = user
                                            showGoogleRecyclerDialog = true
                                        } else if (!hasNavigated) {
                                            hasNavigated = true
                                            Toast.makeText(context, "Welcome back, ${user.displayName}!", Toast.LENGTH_SHORT).show()
                                            onLoginSuccess(user)
                                        }
                                    } else if (!hasNavigated) {
                                        hasNavigated = true
                                        Toast.makeText(context, "Welcome, ${user.displayName}!", Toast.LENGTH_SHORT).show()
                                        onLoginSuccess(user)
                                    }
                                }.onFailure { error ->
                                    errorMessage = error.localizedMessage ?: "Google sign in was cancelled or failed."
                                }
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            AuthSwitchPrompt(
                prompt = "New to Warbage?",
                actionLabel = "Create account",
                onClick = onNavigateToSignup
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Quiet footer strip for Google Play tester demo accounts
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "QUICK DEMO ACCESS",
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    letterSpacing = 0.8.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DemoAccessPill(
                        label = "Demo Collector",
                        icon = Icons.Default.Person,
                        enabled = !isLoading,
                        onClick = {
                            focusManager.clearFocus()
                            isLoading = true
                            errorMessage = null
                            scope.launch {
                                val result = authManager.signInAsDemoUser("collector")
                                isLoading = false
                                result.onSuccess { onLoginSuccess(it) }
                                    .onFailure { errorMessage = it.localizedMessage }
                            }
                        }
                    )
                    DemoAccessPill(
                        label = "Demo Recycler",
                        icon = Icons.Default.Factory,
                        enabled = !isLoading,
                        onClick = {
                            focusManager.clearFocus()
                            isLoading = true
                            errorMessage = null
                            scope.launch {
                                val result = authManager.signInAsDemoUser("recycler")
                                isLoading = false
                                result.onSuccess { onLoginSuccess(it) }
                                    .onFailure { errorMessage = it.localizedMessage }
                            }
                        }
                    )
                }
            }
        }
    }

    if (showForgotPasswordDialog) {
        AlertDialog(
            onDismissRequest = { if (!isSendingResetEmail) showForgotPasswordDialog = false },
            title = {
                Text("Reset Password", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "Enter your registered email address below. We'll send you a password reset link so you can set a password for your account.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    GlassTextField(
                        value = forgotPasswordEmail,
                        onValueChange = { forgotPasswordEmail = it },
                        label = "Email Address",
                        placeholder = "name@domain.com"
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (forgotPasswordEmail.isBlank()) {
                            Toast.makeText(context, "Please enter an email address", Toast.LENGTH_SHORT).show()
                            return@TextButton
                        }
                        isSendingResetEmail = true
                        scope.launch {
                            val res = authManager.sendPasswordResetEmail(forgotPasswordEmail)
                            isSendingResetEmail = false
                            showForgotPasswordDialog = false
                            res.onSuccess {
                                Toast.makeText(
                                    context,
                                    "Password reset link sent to $forgotPasswordEmail! Please check your inbox.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }.onFailure { err ->
                                Toast.makeText(
                                    context,
                                    err.localizedMessage ?: "Failed to send reset email.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    },
                    enabled = !isSendingResetEmail
                ) {
                    Text("Send Reset Link", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showForgotPasswordDialog = false },
                    enabled = !isSendingResetEmail
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showGoogleRecyclerDialog && pendingGoogleUser != null) {
        GoogleRecyclerCompletionDialog(
            pendingUser = pendingGoogleUser!!,
            onConfirm = { recyclerEntity ->
                scope.launch {
                    database.recyclerDao().insertRecycler(recyclerEntity)
                    showGoogleRecyclerDialog = false
                    onLoginSuccess(pendingGoogleUser!!)
                }
            },
            onCancel = {
                scope.launch {
                    authManager.logout()
                    showGoogleRecyclerDialog = false
                }
            }
        )
    }

    if (showEmailNotVerifiedDialog) {
        AlertDialog(
            onDismissRequest = { showEmailNotVerifiedDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.MarkEmailUnread,
                    contentDescription = null,
                    tint = CyanBright,
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text("Verify Your Email First", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "We sent a verification link to:\n$unverifiedEmailAddress",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Please check your inbox (or spam folder) and click the link to verify your account. You cannot log in until your email is verified.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            val res = authManager.resendVerificationEmail(unverifiedEmailAddress, password)
                            res.onSuccess {
                                Toast.makeText(context, "Verification email resent! Please check your inbox.", Toast.LENGTH_SHORT).show()
                            }.onFailure { e ->
                                Toast.makeText(context, "Failed to resend: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) {
                    Text("Resend Verification Email", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmailNotVerifiedDialog = false }) {
                    Text("Dismiss")
                }
            }
        )
    }
}

@Composable
private fun DemoAccessPill(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .liquidGlass(
                shape = CircleShape,
                blurRadius = 10.dp,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                borderAlpha = 0.25f,
                elevation = 0.dp
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
