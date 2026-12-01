package com.warbage.recycling.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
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
import com.warbage.recycling.data.entity.RecyclerEntity
import com.warbage.recycling.data.entity.UpgradeRequestEntity
import com.warbage.recycling.data.repository.RecyclerRepository
import com.warbage.recycling.data.repository.UpgradeRequestRepository
import com.warbage.recycling.data.repository.UserRepository
import com.warbage.recycling.network.AdminUserUpdateRequest
import com.warbage.recycling.network.BackendUser
import com.warbage.recycling.network.RetrofitClient
import com.warbage.recycling.ui.components.StatusBadge
import com.warbage.recycling.ui.glass.GlassButton
import com.warbage.recycling.ui.glass.GlassCard
import com.warbage.recycling.ui.glass.GlassIconButton
import com.warbage.recycling.ui.glass.GlassTextField
import com.warbage.recycling.ui.glass.LiquidSegmentedTabs
import com.warbage.recycling.ui.glass.LiquidTopAppBar
import com.warbage.recycling.ui.glass.liquidGlass
import com.warbage.recycling.ui.theme.CyanBright
import com.warbage.recycling.ui.theme.EmeraldBright
import com.warbage.recycling.ui.theme.GoldBright
import com.warbage.recycling.ui.theme.StatusRejected
import kotlinx.coroutines.launch
import retrofit2.HttpException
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
    val userRepo = remember { UserRepository(database.userDao()) }
    val recyclerRepo = remember { RecyclerRepository(database.recyclerDao()) }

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

    var allUsers by remember { mutableStateOf<List<BackendUser>>(emptyList()) }
    var mainSectionTab by remember { mutableIntStateOf(0) } // 0 = Upgrade Requests, 1 = Users
    var selectedRequestTab by remember { mutableIntStateOf(0) }
    var selectedUserFilterTab by remember { mutableIntStateOf(0) } // 0 = All, 1 = Collectors, 2 = Recyclers, 3 = Suspended
    var userSearchQuery by remember { mutableStateOf("") }

    var showLogoutConfirm by remember { mutableStateOf(false) }
    var isSyncing by remember { mutableStateOf(false) }
    var syncError by remember { mutableStateOf<String?>(null) }
    var busyRequestId by remember { mutableStateOf<Int?>(null) }

    var managedUser by remember { mutableStateOf<BackendUser?>(null) }
    var userPendingDelete by remember { mutableStateOf<BackendUser?>(null) }
    var isMutatingUser by remember { mutableStateOf(false) }

    val handlePossibleAuthError: suspend (Throwable) -> Boolean = { err ->
        val cause = (err as? HttpException) ?: (err.cause as? HttpException)
        if (cause != null && (cause.code() == 401 || cause.code() == 403)) {
            Toast.makeText(
                context,
                "Admin session expired or unauthorized. Please sign in again.",
                Toast.LENGTH_LONG
            ).show()
            authManager.logout()
            onLogout()
            true
        } else {
            false
        }
    }

    val ensureAdminSessionOrExit: suspend () -> Boolean = {
        val currentUser = userRepo.getLastActiveUserSync()
        authManager.restoreNetworkSession(currentUser)
        if (!authManager.hasValidAdminSession(currentUser)) {
            Toast.makeText(context, "Unauthorized: Admin session required.", Toast.LENGTH_LONG).show()
            authManager.logout()
            onLogout()
            false
        } else {
            true
        }
    }

    val refreshAll: () -> Unit = {
        scope.launch {
            if (!ensureAdminSessionOrExit()) return@launch
            isSyncing = true
            syncError = null
            var firstError: String? = null

            val reqRes = upgradeRequestRepo.syncWithBackend(
                localUser = null,
                recyclerDao = database.recyclerDao(),
                userDao = database.userDao()
            )
            reqRes.onFailure { err ->
                if (handlePossibleAuthError(err)) {
                    isSyncing = false
                    return@launch
                }
                firstError = err.localizedMessage ?: "Failed to sync upgrade requests."
            }

            try {
                allUsers = RetrofitClient.api.adminGetUsers()
            } catch (err: Exception) {
                if (handlePossibleAuthError(err)) {
                    isSyncing = false
                    return@launch
                }
                if (firstError == null) {
                    firstError = RetrofitClient.describeError(err)
                }
            }

            syncError = firstError
            isSyncing = false
        }
    }

    LaunchedEffect(Unit) {
        refreshAll()
    }

    val collectorCount = remember(allUsers) {
        allUsers.count { it.role.equals("COLLECTOR", ignoreCase = true) }
    }
    val recyclerCount = remember(allUsers) {
        allUsers.count { it.role.equals("RECYCLER", ignoreCase = true) }
    }
    val suspendedCount = remember(allUsers) {
        allUsers.count { it.status.equals("SUSPENDED", ignoreCase = true) }
    }

    val filteredUsers = remember(allUsers, selectedUserFilterTab, userSearchQuery) {
        val q = userSearchQuery.trim().lowercase()
        allUsers.filter { u ->
            val matchesFilter = when (selectedUserFilterTab) {
                1 -> u.role.equals("COLLECTOR", ignoreCase = true)
                2 -> u.role.equals("RECYCLER", ignoreCase = true)
                3 -> u.status.equals("SUSPENDED", ignoreCase = true)
                else -> true
            }
            val matchesSearch = q.isEmpty() ||
                u.name.lowercase().contains(q) ||
                u.email.lowercase().contains(q) ||
                u.phone.lowercase().contains(q) ||
                u.userId.lowercase().contains(q) ||
                (u.location?.lowercase()?.contains(q) == true)
            matchesFilter && matchesSearch
        }
    }

    val displayedRequests = when (selectedRequestTab) {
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
                                imageVector = Icons.Default.AdminPanelSettings,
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
                                text = if (mainSectionTab == 0) {
                                    "Recycler Upgrade Requests"
                                } else {
                                    "Users & Account Management"
                                },
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                },
                actions = {
                    GlassIconButton(
                        onClick = { if (!isSyncing) refreshAll() },
                        enabled = !isSyncing,
                        tint = CyanBright.copy(alpha = 0.16f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Admin Data",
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

            // Top-level Workspace Switcher: Upgrade Requests vs Users Directory
            LiquidSegmentedTabs(
                tabs = listOf(
                    "Requests (${pendingRequests.size})",
                    "Users (${allUsers.size})"
                ),
                selectedTabIndex = mainSectionTab,
                onTabSelected = { mainSectionTab = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            )

            if (mainSectionTab == 0) {
                // Upgrade Requests Summary Overview Card
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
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

                LiquidSegmentedTabs(
                    tabs = listOf(
                        "Pending (${pendingRequests.size})",
                        "Reviewed (${reviewedRequests.size})",
                        "All (${allRequests.size})"
                    ),
                    selectedTabIndex = selectedRequestTab,
                    onTabSelected = { selectedRequestTab = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                )

                if (displayedRequests.isEmpty()) {
                    AdminEmptyCard(
                        icon = Icons.Default.Inbox,
                        title = when (selectedRequestTab) {
                            0 -> "No Pending Requests"
                            1 -> "No Reviewed Requests"
                            else -> "No Upgrade Requests Yet"
                        },
                        subtitle = "Collector applications to become licensed recyclers will appear here."
                    )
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
                                        if (!ensureAdminSessionOrExit()) return@launch
                                        busyRequestId = request.id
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
                                            try {
                                                allUsers = RetrofitClient.api.adminGetUsers()
                                            } catch (_: Exception) {}
                                        }.onFailure { err ->
                                            if (!handlePossibleAuthError(err)) {
                                                Toast.makeText(
                                                    context,
                                                    "Failed to sync approval: ${err.localizedMessage ?: "check server"}",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                },
                                onReject = {
                                    scope.launch {
                                        if (!ensureAdminSessionOrExit()) return@launch
                                        busyRequestId = request.id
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
                                            if (!handlePossibleAuthError(err)) {
                                                Toast.makeText(
                                                    context,
                                                    "Failed to sync rejection: ${err.localizedMessage ?: "check server"}",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            } else {
                // Users Management Tab
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(24.dp),
                    elevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AdminStatTile(
                            icon = Icons.Default.Groups,
                            label = "Total",
                            count = allUsers.size,
                            accent = CyanBright,
                            modifier = Modifier.weight(1f)
                        )
                        AdminStatTile(
                            icon = Icons.Default.Person,
                            label = "Collectors",
                            count = collectorCount,
                            accent = EmeraldBright,
                            modifier = Modifier.weight(1f)
                        )
                        AdminStatTile(
                            icon = Icons.Default.Factory,
                            label = "Recyclers",
                            count = recyclerCount,
                            accent = GoldBright,
                            modifier = Modifier.weight(1f)
                        )
                        AdminStatTile(
                            icon = Icons.Default.Block,
                            label = "Suspended",
                            count = suspendedCount,
                            accent = StatusRejected,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                GlassTextField(
                    value = userSearchQuery,
                    onValueChange = { userSearchQuery = it },
                    label = "Search users",
                    placeholder = "Name, email, phone, or UID...",
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    trailingIcon = if (userSearchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { userSearchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search"
                                )
                            }
                        }
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                )

                LiquidSegmentedTabs(
                    tabs = listOf("All", "Collectors", "Recyclers", "Suspended"),
                    selectedTabIndex = selectedUserFilterTab,
                    onTabSelected = { selectedUserFilterTab = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                )

                if (filteredUsers.isEmpty()) {
                    AdminEmptyCard(
                        icon = Icons.Default.ManageAccounts,
                        title = "No Matching Users",
                        subtitle = if (allUsers.isEmpty()) {
                            "Registered users from the server will appear here once synced."
                        } else {
                            "Try clearing your search or switching the role/status filter."
                        }
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(filteredUsers, key = { it.userId }) { userItem ->
                            UserAdminCard(
                                user = userItem,
                                onManageClick = { managedUser = userItem }
                            )
                        }
                    }
                }
            }
        }
    }

    managedUser?.let { targetUser ->
        ManageUserAccountDialog(
            user = targetUser,
            isBusy = isMutatingUser,
            onDismiss = { if (!isMutatingUser) managedUser = null },
            onSave = { updateReq ->
                scope.launch {
                    if (!ensureAdminSessionOrExit()) return@launch
                    isMutatingUser = true
                    try {
                        val updated = RetrofitClient.api.adminUpdateUser(targetUser.userId, updateReq)
                        allUsers = allUsers.map { if (it.userId == updated.userId) updated else it }
                        if (updated.role.equals("RECYCLER", ignoreCase = true) && !updated.status.equals("SUSPENDED", ignoreCase = true)) {
                            val localExisting = database.recyclerDao().getRecyclerByNameOnce(updated.name)
                            if (localExisting == null) {
                                database.recyclerDao().insertRecycler(
                                    RecyclerEntity(
                                        name = updated.name,
                                        location = updated.location?.ifBlank { "India" } ?: "India",
                                        latitude = 20.5937,
                                        longitude = 78.9629,
                                        materials = updated.materialsHandled?.ifBlank { "PCB, Battery, Mobile" } ?: "PCB, Battery, Mobile",
                                        pricePerKg = updated.pricePerKg?.toInt() ?: 500,
                                        authorized = updated.authorized ?: true
                                    )
                                )
                            } else {
                                database.recyclerDao().insertRecycler(
                                    localExisting.copy(
                                        location = updated.location?.ifBlank { localExisting.location } ?: localExisting.location,
                                        authorized = updated.authorized ?: localExisting.authorized
                                    )
                                )
                            }
                        } else {
                            database.recyclerDao().getRecyclerByNameOnce(targetUser.name)?.let {
                                database.recyclerDao().deleteRecycler(it)
                            }
                        }
                        recyclerRepo.syncWithBackend()
                        isMutatingUser = false
                        managedUser = null
                        Toast.makeText(context, "Updated account for ${updated.name}", Toast.LENGTH_SHORT).show()
                    } catch (err: Exception) {
                        isMutatingUser = false
                        if (!handlePossibleAuthError(err)) {
                            Toast.makeText(
                                context,
                                "Update failed: ${RetrofitClient.describeError(err)}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            },
            onRequestDelete = {
                managedUser = null
                userPendingDelete = targetUser
            }
        )
    }

    userPendingDelete?.let { deleteTarget ->
        AlertDialog(
            onDismissRequest = { if (!isMutatingUser) userPendingDelete = null },
            title = {
                Text("Delete User Account?", fontWeight = FontWeight.Bold, color = StatusRejected)
            },
            text = {
                Text(
                    "Permanently delete ${deleteTarget.name} (${deleteTarget.email.ifBlank { deleteTarget.userId }})? Their open lots and pending requests will be cleaned up."
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !isMutatingUser,
                    onClick = {
                        scope.launch {
                            if (!ensureAdminSessionOrExit()) return@launch
                            isMutatingUser = true
                            try {
                                RetrofitClient.api.adminDeleteUser(deleteTarget.userId)
                                allUsers = allUsers.filterNot { it.userId == deleteTarget.userId }
                                database.recyclerDao().getRecyclerByNameOnce(deleteTarget.name)?.let {
                                    database.recyclerDao().deleteRecycler(it)
                                }
                                upgradeRequestRepo.syncWithBackend(
                                    localUser = null,
                                    recyclerDao = database.recyclerDao(),
                                    userDao = database.userDao()
                                )
                                isMutatingUser = false
                                userPendingDelete = null
                                Toast.makeText(context, "Deleted ${deleteTarget.name}", Toast.LENGTH_SHORT).show()
                            } catch (err: Exception) {
                                isMutatingUser = false
                                if (!handlePossibleAuthError(err)) {
                                    Toast.makeText(
                                        context,
                                        "Delete failed: ${RetrofitClient.describeError(err)}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    }
                ) {
                    Text("Delete", fontWeight = FontWeight.Bold, color = StatusRejected)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isMutatingUser,
                    onClick = { userPendingDelete = null }
                ) {
                    Text("Cancel")
                }
            }
        )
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
private fun AdminEmptyCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassCard(
            modifier = Modifier.fillMaxWidth(0.92f),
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
                        imageVector = icon,
                        contentDescription = null,
                        tint = CyanBright,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun UserAdminCard(
    user: BackendUser,
    onManageClick: () -> Unit
) {
    val isRecycler = user.role.equals("RECYCLER", ignoreCase = true)
    val isSuspended = user.status.equals("SUSPENDED", ignoreCase = true)
    val roleAccent = if (isRecycler) CyanBright else EmeraldBright

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        elevation = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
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
                                tint = roleAccent.copy(alpha = 0.18f),
                                borderAlpha = 0.45f,
                                elevation = 1.dp
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isRecycler) Icons.Default.Factory else Icons.Default.Person,
                            contentDescription = null,
                            tint = roleAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = user.name.ifBlank { "Unnamed User" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${if (isRecycler) "RECYCLER" else "COLLECTOR"} • ${user.authProvider ?: "email"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = roleAccent,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                StatusBadge(status = if (isSuspended) "suspended" else "active")
            }

            if (user.email.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Email,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = user.email,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (user.phone.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Phone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = user.phone,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (isRecycler && !user.location.isNullOrBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.LocationOn,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "${user.location}${if (user.authorized == true) " (Verified)" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = "UID: ${user.userId.take(18)}${if (user.userId.length > 18) "..." else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                }

                GlassButton(
                    onClick = onManageClick,
                    tint = CyanBright.copy(alpha = 0.22f),
                    shape = RoundedCornerShape(14.dp),
                    elevation = 2.dp
                ) {
                    Icon(
                        imageVector = Icons.Default.ManageAccounts,
                        contentDescription = null,
                        tint = CyanBright,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Manage",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = CyanBright
                    )
                }
            }
        }
    }
}

@Composable
private fun ManageUserAccountDialog(
    user: BackendUser,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (AdminUserUpdateRequest) -> Unit,
    onRequestDelete: () -> Unit
) {
    var name by remember(user.userId) { mutableStateOf(user.name) }
    var phone by remember(user.userId) { mutableStateOf(user.phone) }
    var isRecycler by remember(user.userId) { mutableStateOf(user.role.equals("RECYCLER", ignoreCase = true)) }
    var isSuspended by remember(user.userId) { mutableStateOf(user.status.equals("SUSPENDED", ignoreCase = true)) }
    var location by remember(user.userId) { mutableStateOf(user.location ?: "") }
    var authorized by remember(user.userId) { mutableStateOf(user.authorized == true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Manage User Account", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = user.email.ifBlank { user.userId },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Display / Facility Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Phone Number") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Account Role",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !isRecycler,
                        onClick = { isRecycler = false },
                        label = { Text("Collector") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = isRecycler,
                        onClick = { isRecycler = true },
                        label = { Text("Recycler") },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (isRecycler) {
                    OutlinedTextField(
                        value = location,
                        onValueChange = { location = it },
                        label = { Text("Facility Location") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Verified / Authorized Recycler",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Switch(
                            checked = authorized,
                            onCheckedChange = { authorized = it }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Suspend Account",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSuspended) StatusRejected else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Blocks login & API requests",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isSuspended,
                        onCheckedChange = { isSuspended = it }
                    )
                }

                HorizontalDivider()

                TextButton(
                    enabled = !isBusy,
                    onClick = onRequestDelete,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteForever,
                        contentDescription = null,
                        tint = StatusRejected,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Delete User Permanently",
                        color = StatusRejected,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isBusy && name.isNotBlank(),
                onClick = {
                    onSave(
                        AdminUserUpdateRequest(
                            name = name.trim(),
                            phone = phone.trim(),
                            role = if (isRecycler) "RECYCLER" else "COLLECTOR",
                            status = if (isSuspended) "SUSPENDED" else "ACTIVE",
                            authorized = if (isRecycler) authorized else false,
                            location = if (isRecycler) location.trim() else null
                        )
                    )
                }
            ) {
                Text(if (isBusy) "Saving..." else "Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(enabled = !isBusy, onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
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
            .padding(vertical = 12.dp, horizontal = 6.dp),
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
