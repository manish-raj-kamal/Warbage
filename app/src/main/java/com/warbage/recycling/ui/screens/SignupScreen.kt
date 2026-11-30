package com.warbage.recycling.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Factory
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.warbage.recycling.auth.AuthManager
import com.warbage.recycling.data.WarbageDatabase
import com.warbage.recycling.data.entity.RecyclerEntity
import com.warbage.recycling.data.entity.UserEntity
import com.warbage.recycling.ui.glass.GlassButton
import com.warbage.recycling.ui.glass.GlassCard
import com.warbage.recycling.ui.glass.GlassTextField
import com.warbage.recycling.ui.glass.LiquidSegmentedTabs
import com.warbage.recycling.ui.glass.liquidGlass
import com.warbage.recycling.ui.theme.CyanBright
import kotlinx.coroutines.launch

@Composable
fun SignupScreen(
    database: WarbageDatabase,
    authManager: AuthManager,
    onSignupSuccess: (UserEntity) -> Unit,
    onNavigateToLogin: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var selectedRoleIndex by remember { mutableIntStateOf(0) } // 0: Collector, 1: Recycler
    val roles = listOf("Collector", "Recycler")
    val roleIcons = listOf(Icons.Default.Person, Icons.Default.Factory)
    val selectedRole = if (selectedRoleIndex == 0) "collector" else "recycler"

    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isPasswordVisible by remember { mutableStateOf(false) }

    var companyName by remember { mutableStateOf("") }
    var facilityLocation by remember { mutableStateOf("") }
    var acceptedMaterials by remember { mutableStateOf("PCB,Batteries,Mobile,Cables") }

    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var showGoogleRecyclerDialog by remember { mutableStateOf(false) }
    var pendingGoogleUser by remember { mutableStateOf<UserEntity?>(null) }

    var isEmailVerificationSent by remember { mutableStateOf(false) }
    var verificationEmailAddress by remember { mutableStateOf("") }
    var pendingRegisteredDisplayName by remember { mutableStateOf("") }
    var isCheckingVerification by remember { mutableStateOf(false) }
    var verificationError by remember { mutableStateOf<String?>(null) }

    val submitSignup: () -> Unit = {
        when {
            name.isBlank() || email.isBlank() || password.isBlank() -> {
                errorMessage = "Please fill in all required fields."
            }
            selectedRole == "recycler" && (companyName.isBlank() || facilityLocation.isBlank()) -> {
                errorMessage = "Please enter your facility name and location."
            }
            password.length < 6 -> {
                errorMessage = "Password must be at least 6 characters."
            }
            else -> {
                focusManager.clearFocus()
                isLoading = true
                errorMessage = null
                scope.launch {
                    val resolvedName = if (selectedRole == "recycler") {
                        companyName.trim().ifEmpty { name.trim() }
                    } else {
                        name.trim()
                    }
                    val result = authManager.signupWithEmail(
                        email = email.trim(),
                        password = password,
                        displayName = resolvedName,
                        role = selectedRole
                    )
                    isLoading = false
                    result.onSuccess {
                        isEmailVerificationSent = true
                        verificationEmailAddress = email.trim()
                        pendingRegisteredDisplayName = resolvedName
                        Toast.makeText(context, "Verification email sent! Please check your inbox.", Toast.LENGTH_LONG).show()
                    }.onFailure { error ->
                        errorMessage = error.localizedMessage ?: "Registration failed."
                    }
                }
            }
        }
    }

    if (isEmailVerificationSent) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                shape = RoundedCornerShape(28.dp),
                borderAlpha = 0.42f,
                elevation = 6.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .liquidGlass(
                                shape = CircleShape,
                                blurRadius = 20.dp,
                                tint = CyanBright.copy(alpha = 0.22f),
                                borderAlpha = 0.6f
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.MarkEmailUnread,
                            contentDescription = "Verify Email",
                            modifier = Modifier.size(36.dp),
                            tint = CyanBright
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "Verify Your Email",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "We have sent a verification link to:\n$verificationEmailAddress",
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Please check your inbox (and spam folder), open the email from Warbage, and click the link to activate your account.",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (verificationError != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        AuthErrorBanner(errorMessage = verificationError)
                    }

                    Spacer(modifier = Modifier.height(22.dp))

                    AuthPrimaryButton(
                        text = "I've Verified My Email",
                        enabled = !isCheckingVerification,
                        isLoading = isCheckingVerification,
                        onClick = {
                            isCheckingVerification = true
                            verificationError = null
                            scope.launch {
                                val result = authManager.verifyEmailAndActivate(
                                    displayName = pendingRegisteredDisplayName,
                                    role = selectedRole
                                )
                                isCheckingVerification = false
                                result.onSuccess { user ->
                                    if (selectedRole == "recycler") {
                                        database.recyclerDao().insertRecycler(
                                            RecyclerEntity(
                                                name = companyName.trim().ifEmpty { name.trim() },
                                                location = facilityLocation.trim().ifEmpty { "Local Area" },
                                                latitude = 20.5937,
                                                longitude = 78.9629,
                                                materials = acceptedMaterials.trim().ifEmpty { "PCB,Batteries,Mobile,Cables" },
                                                pricePerKg = 500,
                                                authorized = true
                                            )
                                        )
                                    }
                                    Toast.makeText(context, "Email verified successfully! Welcome to Warbage.", Toast.LENGTH_SHORT).show()
                                    onSignupSuccess(user)
                                }.onFailure { error ->
                                    verificationError = error.localizedMessage ?: "Email not verified yet. Please click the link in your email first."
                                }
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    GlassButton(
                        onClick = {
                            scope.launch {
                                val res = authManager.resendVerificationEmail()
                                res.onSuccess {
                                    Toast.makeText(context, "Verification email resent! Check your inbox.", Toast.LENGTH_SHORT).show()
                                }.onFailure { e ->
                                    Toast.makeText(context, "Failed to resend: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            text = "Resend Verification Email",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    TextButton(
                        onClick = {
                            isEmailVerificationSent = false
                            scope.launch { authManager.logout() }
                        }
                    ) {
                        Text("Back / Change Email", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    } else {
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
                    title = "Create account",
                    subtitle = "Join the verified e-waste exchange"
                )

                Spacer(modifier = Modifier.height(22.dp))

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

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LiquidSegmentedTabs(
                                tabs = roles,
                                icons = roleIcons,
                                selectedTabIndex = selectedRoleIndex,
                                onTabSelected = {
                                    selectedRoleIndex = it
                                    errorMessage = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = if (selectedRole == "recycler") {
                                    "Licensed recycler yard collecting & processing e-waste"
                                } else {
                                    "Sell or recycle e-waste from home or business"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        GlassTextField(
                            value = name,
                            onValueChange = {
                                name = it
                                errorMessage = null
                            },
                            label = if (selectedRole == "recycler") "Contact Person" else "Full Name",
                            placeholder = "e.g. Alex Green",
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                imeAction = ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            )
                        )

                        AnimatedVisibility(
                            visible = selectedRole == "recycler",
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                GlassTextField(
                                    value = companyName,
                                    onValueChange = {
                                        companyName = it
                                        errorMessage = null
                                    },
                                    label = "Facility / Company Name",
                                    placeholder = "e.g. Green Recycle Yard Ltd",
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Business,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Text,
                                        imeAction = ImeAction.Next
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onNext = { focusManager.moveFocus(FocusDirection.Down) }
                                    )
                                )

                                GlassTextField(
                                    value = facilityLocation,
                                    onValueChange = {
                                        facilityLocation = it
                                        errorMessage = null
                                    },
                                    label = "Facility Location",
                                    placeholder = "e.g. Mumbai, Maharashtra",
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.LocationOn,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Text,
                                        imeAction = ImeAction.Next
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onNext = { focusManager.moveFocus(FocusDirection.Down) }
                                    )
                                )

                                GlassTextField(
                                    value = acceptedMaterials,
                                    onValueChange = {
                                        acceptedMaterials = it
                                        errorMessage = null
                                    },
                                    label = "Accepted E-Waste Types",
                                    placeholder = "e.g. PCB,Batteries,Mobile,Cables",
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Inventory,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Text,
                                        imeAction = ImeAction.Next
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onNext = { focusManager.moveFocus(FocusDirection.Down) }
                                    )
                                )
                            }
                        }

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
                            label = "Password",
                            placeholder = "At least 6 characters",
                            imeAction = ImeAction.Done,
                            keyboardActions = KeyboardActions(onDone = { submitSignup() })
                        )

                        Spacer(modifier = Modifier.height(2.dp))

                        AuthPrimaryButton(
                            text = if (selectedRole == "recycler") "Register Recycler Yard" else "Create Account",
                            onClick = submitSignup,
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
                                    val result = authManager.signInWithGoogle(context, role = selectedRole)
                                    isLoading = false
                                    result.onSuccess { user ->
                                        if (selectedRole == "recycler") {
                                            pendingGoogleUser = user
                                            showGoogleRecyclerDialog = true
                                        } else {
                                            onSignupSuccess(user)
                                        }
                                    }.onFailure { error ->
                                        errorMessage = error.localizedMessage ?: "Google Sign-Up failed."
                                    }
                                }
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                AuthSwitchPrompt(
                    prompt = "Already have an account?",
                    actionLabel = "Sign in",
                    onClick = onNavigateToLogin
                )
            }
        }
    }

    if (showGoogleRecyclerDialog && pendingGoogleUser != null) {
        GoogleRecyclerCompletionDialog(
            pendingUser = pendingGoogleUser!!,
            onConfirm = { recyclerEntity ->
                scope.launch {
                    database.recyclerDao().insertRecycler(recyclerEntity)
                    showGoogleRecyclerDialog = false
                    onSignupSuccess(pendingGoogleUser!!)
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
}
