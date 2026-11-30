package com.warbage.recycling.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Factory
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.warbage.recycling.auth.AuthManager
import com.warbage.recycling.data.WarbageDatabase
import com.warbage.recycling.data.entity.UpgradeRequestEntity
import com.warbage.recycling.data.repository.UpgradeRequestRepository
import com.warbage.recycling.network.RetrofitClient
import com.warbage.recycling.ui.components.StatusBadge
import com.warbage.recycling.ui.glass.GlassButton
import com.warbage.recycling.ui.glass.GlassCard
import com.warbage.recycling.ui.glass.GlassIconButton
import com.warbage.recycling.ui.glass.LiquidSegmentedTabs
import com.warbage.recycling.ui.glass.LiquidTopAppBar
import com.warbage.recycling.ui.glass.liquidGlass
import com.warbage.recycling.ui.theme.CyanBright
import com.warbage.recycling.ui.theme.EmeraldBright
import com.warbage.recycling.ui.theme.GoldBright
import com.warbage.recycling.ui.theme.StatusRejected
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun AdminPanelScreen(
    database: WarbageDatabase,
    authManager: AuthManager,
    onLogout: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val upgradeRequestRepo = remember { UpgradeRequestRepository(database.upgradeRequestDao()) }

    val allRequests by upgradeRequestRepo.getAllRequests().collectAsState(initial = emptyList())
    val pendingRequests = remember(allRequests) {
        allRequests.filter { it.status.equals("pending", ignoreCase = true) }
    }
    val reviewedRequests = remember(allRequests) {
        allRequests.filter { !it.status.equals("pending", ignoreCase = true) }
    }
    val approvedCount = remember(allRequests) {
        allRequests.count { it.status.equals("approved", ignoreCase = true) }
    }
    val rejectedCount = remember(allRequests) {
        allRequests.count { it.status.equals("rejected", ignoreCase = true) }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var isSyncing by remember { mutableStateOf(false) }
    var syncError by remember { mutableStateOf<String?>(null) }
    var busyRequestId by remember { mutableStateOf<Int?>(null) }

    val refreshRequests: () -> Unit = {
        scope.launch {
            isSyncing = true
            syncError = null
            RetrofitClient.demoUserId = null
            RetrofitClient.adminToken = RetrofitClient.ADMIN_TOKEN
            val res = upgradeRequestRepo.syncWithBackend(
                localUser = null,
                recyclerDao = database.recyclerDao(),
                userDao = database.userDao()
            )
            isSyncing = false
            res.onFailure { err ->
                syncError = err.localizedMessage ?: "Failed to sync upgrade requests from server."
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshRequests()
    }

    val displayedRequests = when (selectedTab) {
        0 -> pendingRequests
        1 -> reviewedRequests
        else -> allRequests
    }

    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()) }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            LiquidTopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .liquidGlass(
                                    shape = CircleShape,
                                    blurRadius = 12.dp,
                                    tint = CyanBright.copy(alpha = 0.22f),
                                    borderAlpha = 0.5f,
                                    elevation = 2.dp
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Factory,
                                contentDescription = null,
                                tint = CyanBright,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Admin Panel",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Recycler Upgrade Requests",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                },
                actions = {
                    GlassIconButton(
                        onClick = { if (!isSyncing) refreshRequests() },
                        enabled = !isSyncing,
                        tint = CyanBright.copy(alpha = 0.16f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Requests",
                            tint = CyanBright,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    GlassIconButton(
                        onClick = { showLogoutConfirm = true },
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = "Sign Out",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (isSyncing) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    color = CyanBright
                )
            }

            syncError?.let { err ->
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(16.dp),
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                    borderAlpha = 0.4f,
                    elevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Cloud sync failed: $err",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Summary Overview Card
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                shape = RoundedCornerShape(24.dp),
                elevation = 4.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AdminStatTile(
                        icon = Icons.Default.HourglassTop,
                        label = "Pending",
                        count = pendingRequests.size,
                        accent = GoldBright,
                        modifier = Modifier.weight(1f)
                    )
                    AdminStatTile(
                        icon = Icons.Default.CheckCircle,
                        label = "Approved",
                        count = approvedCount,
                        accent = EmeraldBright,
                        modifier = Modifier.weight(1f)
                    )
                    AdminStatTile(
                        icon = Icons.Default.Close,
                        label = "Rejected",
                        count = rejectedCount,
                        accent = StatusRejected,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Segmented Tabs
            LiquidSegmentedTabs(
                tabs = listOf(
                    "Pending (${pendingRequests.size})",
                    "Reviewed (${reviewedRequests.size})",
                    "All (${allRequests.size})"
                ),
                selectedTabIndex = selectedTab,
                onTabSelected = { selectedTab = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            )

            if (displayedRequests.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(0.9f),
                        shape = RoundedCornerShape(26.dp),
                        elevation = 4.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(60.dp)
                                    .liquidGlass(
                                        shape = CircleShape,
                                        blurRadius = 14.dp,
                                        tint = CyanBright.copy(alpha = 0.16f),
                                        borderAlpha = 0.4f,
                                        elevation = 2.dp
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Inbox,
                                    contentDescription = null,
                                    tint = CyanBright,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = when (selectedTab) {
                                    0 -> "No Pending Requests"
                                    1 -> "No Reviewed Requests"
                                    else -> "No Upgrade Requests Yet"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Collector applications to become licensed recyclers will appear here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(displayedRequests, key = { it.id }) { request ->
                        val isBusy = busyRequestId == request.id
                        UpgradeRequestAdminCard(
                            request = request,
                            formattedDate = dateFormat.format(Date(request.dateRequested)),
                            isBusy = isBusy,
                            onApprove = {
                                scope.launch {
                                    busyRequestId = request.id
                                    RetrofitClient.demoUserId = null
                                    RetrofitClient.adminToken = RetrofitClient.ADMIN_TOKEN
                                    val res = upgradeRequestRepo.updateStatus(
                                        request = request,
                                        newStatus = "approved",
                                        recyclerDao = database.recyclerDao(),
                                        userDao = database.userDao()
                                    )
                                    busyRequestId = null
                                    res.onSuccess {
                                        syncError = null
                                        Toast.makeText(
                                            context,
                                            "Approved ${request.recyclerName} as Licensed Recycler",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }.onFailure { err ->
                                        Toast.makeText(
                                            context,
                                            "Failed to sync approval: ${err.localizedMessage ?: "check server"}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            },
                            onReject = {
                                scope.launch {
                                    busyRequestId = request.id
                                    RetrofitClient.demoUserId = null
                                    RetrofitClient.adminToken = RetrofitClient.ADMIN_TOKEN
                                    val res = upgradeRequestRepo.updateStatus(
                                        request = request,
                                        newStatus = "rejected",
                                        recyclerDao = database.recyclerDao(),
                                        userDao = database.userDao()
                                    )
                                    busyRequestId = null
                                    res.onSuccess {
                                        syncError = null
                                        Toast.makeText(
                                            context,
                                            "Rejected request from ${request.recyclerName}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }.onFailure { err ->
                                        Toast.makeText(
                                            context,
                                            "Failed to sync rejection: ${err.localizedMessage ?: "check server"}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = {
                Text("Sign Out", fontWeight = FontWeight.Bold)
            },
            text = {
                Text("Sign out from the Admin Panel?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutConfirm = false
                        scope.launch {
                            authManager.logout()
                            onLogout()
                        }
                    }
                ) {
                    Text("Sign Out", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun AdminStatTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    count: Int,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .liquidGlass(
                shape = RoundedCornerShape(16.dp),
                blurRadius = 10.dp,
                tint = accent.copy(alpha = 0.14f),
                borderAlpha = 0.35f,
                elevation = 1.dp
            )
            .padding(vertical = 12.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "$count",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun UpgradeRequestAdminCard(
    request: UpgradeRequestEntity,
    formattedDate: String,
    isBusy: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    val isPending = request.status.equals("pending", ignoreCase = true)

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        elevation = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .liquidGlass(
                                shape = CircleShape,
                                blurRadius = 10.dp,
                                tint = CyanBright.copy(alpha = 0.18f),
                                borderAlpha = 0.45f,
                                elevation = 1.dp
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Factory,
                            contentDescription = null,
                            tint = CyanBright,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = request.recyclerName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.LocationOn,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = request.location,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))
                StatusBadge(status = request.status)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "UID: ${request.userId.take(16)}${if (request.userId.length > 16) "..." else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    text = formattedDate,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isPending) {
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    GlassButton(
                        onClick = onReject,
                        enabled = !isBusy,
                        isLoading = isBusy,
                        modifier = Modifier.weight(1f),
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(16.dp),
                        elevation = 2.dp
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Reject",
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    GlassButton(
                        onClick = onApprove,
                        enabled = !isBusy,
                        isLoading = isBusy,
                        modifier = Modifier.weight(1.2f),
                        tint = EmeraldBright.copy(alpha = 0.3f),
                        shape = RoundedCornerShape(16.dp),
                        elevation = 2.dp
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = EmeraldBright,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Approve",
                            fontWeight = FontWeight.Bold,
                            color = EmeraldBright
                        )
                    }
                }
            }
        }
    }
}
