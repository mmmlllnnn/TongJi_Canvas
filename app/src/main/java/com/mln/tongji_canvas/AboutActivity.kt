package com.mln.tongji_canvas

import android.annotation.SuppressLint
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.mln.tongji_canvas.BuildConfig
import com.mln.tongji_canvas.data.ContributorRepository
import com.mln.tongji_canvas.ui.theme.CanvasPalette
import com.mln.tongji_canvas.ui.theme.Canvas_batch_signTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

class AboutActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Canvas_batch_signTheme {
                AboutScreen(
                    onBackPressed = { finish() }
                )
            }
        }
    }
}

@SuppressLint("LocalContextGetResourceValueCall")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBackPressed: () -> Unit
) {
    var dynamicContent by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val githubUrl = stringResource(R.string.about_github_url)
    
    // 获取动态内容
    LaunchedEffect(Unit) {
        try {
            dynamicContent = withContext(Dispatchers.IO) {
                URL(context.getString(R.string.about_dynamic_content_url)).readText()
            }
        } catch (e: Exception) {
            println("无法获取动态内容: ${e.message}")
            dynamicContent = ""
        } finally {
            isLoading = false
        }
    }
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.about_title)) },
                navigationIcon = {
                    IconButton(onClick = onBackPressed) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.about_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // APP图标、名称和版本号
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // APP图标
                    Image(
                        painter = painterResource(id = R.drawable.batchtj),
                        contentDescription = stringResource(R.string.about_app_icon_desc),
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Fit
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.about_app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
            
            AboutDescription()

            Spacer(Modifier.height(16.dp))

            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CreditGroup(stringResource(R.string.about_section_developer)) {
                    DeveloperRow(
                        name = stringResource(R.string.about_developer_name),
                        onFeedbackClick = { uriHandler.openUri(githubUrl) }
                    )
                }
                ContributorList()
            }

            // 动态内容
            if (dynamicContent.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
                
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Text(
                        text = dynamicContent,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            
            // 底部留白
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun ContributorList() {
    val context = LocalContext.current
    val contributors by remember(context) { ContributorRepository.contributors(context) }
        .collectAsState(initial = emptyList())
    if (contributors.isEmpty()) return

    CreditGroup(stringResource(R.string.about_section_contributors)) {
        contributors.forEach { contributor ->
            DeveloperRow(name = contributor.login, avatarUrl = contributor.avatarUrl)
        }
    }
}

@Composable
private fun CreditGroup(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AboutSectionTitle(label)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (isSystemInDarkTheme()) CanvasPalette.MidnightCard else CanvasPalette.Snow,
                contentColor = MaterialTheme.colorScheme.onSurface
            )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) { content() }
        }
    }
}

@Composable
private fun DeveloperRow(
    name: String,
    avatarUrl: String? = null,
    onFeedbackClick: (() -> Unit)? = null
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val avatar = Modifier.size(40.dp).clip(CircleShape)
        if (avatarUrl == null) {
            Image(
                painter = painterResource(R.drawable.developer),
                contentDescription = stringResource(R.string.about_developer_avatar_desc),
                modifier = avatar,
                contentScale = ContentScale.Crop
            )
        } else {
            Box(
                modifier = avatar.background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = name.take(1).uppercase(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                key(avatarUrl) { ContributorAvatar(avatarUrl) }
            }
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (onFeedbackClick != null) FontWeight.SemiBold else FontWeight.Normal
            )
            if (onFeedbackClick != null) {
                Text(
                    text = stringResource(R.string.about_github_label),
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier.clickable(onClick = onFeedbackClick)
                )
            }
        }
    }
}

@Composable
private fun ContributorAvatar(url: String) {
    val context = LocalContext.current
    var cachedPainter by remember { mutableStateOf<Painter?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val request = remember(context, url, refreshing) {
        ImageRequest.Builder(context)
            .data(url)
            .apply {
                if (refreshing) {
                    // Bypass memory reads so Coil checks disk freshness before going online.
                    memoryCachePolicy(CachePolicy.WRITE_ONLY)
                } else {
                    networkCachePolicy(CachePolicy.DISABLED)
                }
            }
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
        placeholder = cachedPainter,
        error = cachedPainter,
        onSuccess = { state ->
            if (!refreshing) {
                cachedPainter = state.painter
                refreshing = true
            }
        },
        onError = { refreshing = true }
    )
}

@Composable
private fun AboutDescription() {
    ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column {
                AboutSectionTitle(stringResource(R.string.about_section_about))
                Text(stringResource(R.string.about_description))
            }
            Column {
                AboutSectionTitle(stringResource(R.string.about_section_usage))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AboutStep(
                        number = 1,
                        title = stringResource(R.string.about_step_add_title),
                        body = stringResource(R.string.about_step_add_body),
                        hint = stringResource(R.string.about_step_add_hint)
                    )
                    AboutStep(
                        number = 2,
                        title = stringResource(R.string.about_step_save_title),
                        body = stringResource(R.string.about_step_save_body)
                    )
                    AboutStep(
                        number = 3,
                        title = stringResource(R.string.about_step_sign_title),
                        body = stringResource(R.string.about_step_sign_body)
                    )
                    AboutStep(
                        title = stringResource(R.string.about_manual_title),
                        body = stringResource(R.string.about_manual_body)
                    )
                }
            }
            Column {
                AboutSectionTitle(stringResource(R.string.about_section_auth))
                Text(stringResource(R.string.about_auth_body))
            }
            Column {
                AboutSectionTitle(stringResource(R.string.about_section_disclaimer))
                Text(stringResource(R.string.about_disclaimer_usage))
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.about_disclaimer_liability))
            }
        }
    }
}

@Composable
private fun AboutSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 4.dp)
    )
}

@Composable
private fun AboutStep(title: String, body: String, number: Int? = null, hint: String? = null) {
    Row {
        if (number != null) {
            Text(
                text = "$number.",
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(24.dp)
            )
        } else {
            Spacer(Modifier.width(24.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(body)
            if (hint != null) {
                Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
