package com.example.dz2

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import com.google.gson.Gson
import kotlinx.coroutines.*
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query

class MainActivity : ComponentActivity() {
    private val channelId = "photos"
    private lateinit var manager: NotificationManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                channelId,
                getString(R.string.app_name),
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
        if (Build.VERSION.SDK_INT >= 33 && savedInstanceState == null) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1
            )
        }
        val model = ViewModelProvider(this)[PhotoViewModel::class.java]
        setContent {
            PhotoScreen(model) {
                showNotification(it)
            }
        }
    }

    private fun showNotification(number: Int) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return
        val notification = Notification.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_gallery)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.photo_number, number))
            .build()
        manager.notify(number, notification)
    }
}

data class Photo(
    val id: String,
    val dimension_x: Int,
    val dimension_y: Int,
    val path: String
)

data class PhotoResponse(
    val data: List<Photo>,
    val meta: Meta
)

data class Meta(
    val last_page: Int
)

interface PhotoApi {
    @GET("search?purity=100")
    suspend fun getPhotos(@Query("page") page: Int): PhotoResponse
}

class PhotoViewModel(app: Application) : AndroidViewModel(app) {
    private val api = Retrofit.Builder()
        .baseUrl(app.getString(R.string.base_url))
        .addConverterFactory(GsonConverterFactory.create())
        .build()
        .create(PhotoApi::class.java)

    private val prefs = app.getSharedPreferences(
        "wallhaven_cache", Context.MODE_PRIVATE
    )
    private val gson = Gson()

    var photos by mutableStateOf<List<Photo>>(emptyList())
    var loading by mutableStateOf(true)
    var error by mutableStateOf(false)
    var end by mutableStateOf(false)
    var removed by mutableStateOf<List<Photo>>(emptyList())
    private var page = 1

    init {
        viewModelScope.launch {
            photos = withContext(Dispatchers.IO) {
                try {
                    gson.fromJson(
                        prefs.getString("photos", "[]"),
                        Array<Photo>::class.java
                    )?.toList() ?: emptyList()
                } catch (e: Exception) {
                    emptyList()
                }
            }
            if (photos.isNotEmpty()) {
                page = prefs.getInt("page", 1)
                end = prefs.getBoolean("end", false)
            }
            loading = false
            if (photos.isEmpty()) {
                load()
            }
        }
    }

    fun load() {
        if (loading || end || page > 1) return
        loading = true
        error = false
        viewModelScope.launch {
            try {
                val result = api.getPhotos(page)
                photos = (photos + result.data).distinctBy { it.id }
                end = page >= result.meta.last_page || result.data.isEmpty()
                page++
                val list = photos
                val nextPage = page
                val lastPage = end
                withContext(Dispatchers.IO) {
                    prefs.edit()
                        .putString("photos", gson.toJson(list))
                        .putInt("page", nextPage)
                        .putBoolean("end", lastPage)
                        .apply()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = true
            } finally {
                loading = false
            }
        }
    }

    fun remove(photo: Photo){
        photos -= photo
        removed += photo
    }

    fun restore(){
        val photo = removed.lastOrNull() ?: return
        removed = removed.dropLast(1)
        photos += photo
    }
}
@Composable
fun PhotoScreen(model: PhotoViewModel, onClick: (Int) -> Unit) {
    val spacing = dimensionResource(R.dimen.spacing)
    val loadingHeight = dimensionResource(R.dimen.loading_height)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colorResource(R.color.white))
            .systemBarsPadding()
    ) {
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            if (model.photos.isEmpty()) {
                when {
                    model.loading -> Loading()
                    model.error -> ErrorScreen { model.load() }
                    else -> Text(
                        stringResource(R.string.empty),
                        color = colorResource(R.color.black)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(spacing),
                    verticalArrangement = Arrangement.spacedBy(spacing)
                ) {
                    itemsIndexed(model.photos, key = { _, photo -> photo.id }) { index, photo ->
                        PhotoCard(
                            photo,
                            index + 1,
                            { onClick(index + 1) },
                            { model.remove(photo) }
                        )
                    }
                    if (!model.end) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = loadingHeight),
                                contentAlignment = Alignment.Center
                            ) {
                                if (model.error) {
                                    ErrorScreen { model.load() }
                                } else {
                                    Loading()
                                    LaunchedEffect(model.loading, model.photos.size) {
                                        if (!model.loading) {
                                            model.load()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Button(
            onClick = { model.restore() },
            modifier = Modifier.fillMaxWidth().padding(spacing)
        ) {
            Text(stringResource(R.string.restore))
        }
    }
}

@Composable
fun PhotoCard(photo: Photo, number: Int, onClick: () -> Unit, onLongClick: () -> Unit) {
    val spacing = dimensionResource(R.dimen.spacing)
    val loadingHeight = dimensionResource(R.dimen.loading_height)
    val ratio = photo.dimension_x.toFloat() / photo.dimension_y
    var retry by remember { mutableIntStateOf(0) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colorResource(R.color.gray))
            .padding(spacing)
    ) {
        key(retry) {
            SubcomposeAsyncImage(
                model = photo.path,
                contentDescription = stringResource(R.string.photo_number, number),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = loadingHeight)
                    .aspectRatio(ratio),
                contentScale = ContentScale.Fit,
                loading = {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Loading()
                    }
                },
                error = {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        ErrorScreen { retry++ }
                    }
                },
                success = {
                    SubcomposeAsyncImageContent(
                        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                    )
                }
            )
        }
        Text(
            text = stringResource(R.string.photo_number, number),
            color = colorResource(R.color.black),
            modifier = Modifier.padding(spacing)
        )
    }
}

@Composable
fun Loading() {
    CircularProgressIndicator(
        modifier = Modifier.size(dimensionResource(R.dimen.progress_size)),
        color = colorResource(R.color.blue)
    )
}

@Composable
fun ErrorScreen(onRetry: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            stringResource(R.string.error),
            color = colorResource(R.color.black)
        )
        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(
                containerColor = colorResource(R.color.blue)
            )
        ) {
            Text(
                stringResource(R.string.retry),
                color = colorResource(R.color.white)
            )
        }
    }
}