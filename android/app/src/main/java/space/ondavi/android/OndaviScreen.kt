package space.ondavi.android

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class Tab { Home, Search, Library }
private val tabIcons = mapOf(
    Tab.Home to playerIcon("Home", "M3 10.5L12 3l9 7.5V21H3zM9 21v-7h6v7", filled = false),
    Tab.Search to SearchIcon,
    Tab.Library to DiscIcon
)
private val settingsIcon = playerIcon("Settings", "M4 7h16M4 17h16M9 4v6M15 14v6", filled = false)
private val accountIcon = playerIcon("Account", "M12 3a4 4 0 1 0 0 8a4 4 0 0 0 0-8zM4 21v-1a8 6 0 0 1 16 0v1", filled = false)
private val openAudioIcon = playerIcon("Open audio", "M3 7V5h6l2 3h10v12H3zM9 15h6M12 12v6", filled = false)
private data class PlaylistEdit(val playlist: LocalPlaylist? = null, val songs: List<Song> = emptyList())

@Composable
@OptIn(UnstableApi::class)
internal fun OndaviScreen(
    playerController: MediaController?,
    music: MusicSource?,
    playlistSources: PlaylistSources?,
    pendingPlaylistShare: String?,
    onShareOpened: () -> Unit,
    results: List<CatalogEntry>,
    searching: Boolean,
    searchStatus: String?,
    playbackStatus: String?,
    account: AccountCoordinator,
    connect: ConnectCoordinator,
    downloads: OfflineDownloads,
    network: NetworkMode,
    onSearch: (String, CatalogKind?, Boolean) -> Unit,
    onPlay: (Song, AudioQuality) -> Unit,
    onPlayCollection: (List<Song>, Int, Boolean, AudioQuality) -> Unit,
    onEnqueueCollection: (List<Song>, AudioQuality, Boolean) -> Unit,
    onStartRadio: (Song, AudioQuality) -> Unit,
    onPlayArtist: (CatalogEntry, List<Song>, AudioQuality) -> Unit,
    onOpenFile: () -> Unit
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var collection by rememberSaveable { mutableStateOf<String?>(null) }
    var openedDownload by rememberSaveable { mutableStateOf<String?>(null) }
    var downloadReturnTab by rememberSaveable { mutableStateOf<Tab?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var submittedQuery by rememberSaveable { mutableStateOf("") }
    var searchAttempt by rememberSaveable { mutableIntStateOf(0) }
    var searchKind by rememberSaveable { mutableStateOf<CatalogKind?>(null) }
    var catalogPath by rememberSaveable(stateSaver = catalogPathSaver) {
        mutableStateOf(emptyList<CatalogEntry>())
    }
    var focusedCatalogPage by remember { mutableStateOf<CatalogPage?>(null) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var accountOpen by rememberSaveable { mutableStateOf(false) }
    var updatesOpen by rememberSaveable { mutableStateOf(false) }
    var devicesOpen by rememberSaveable { mutableStateOf(false) }
    var returnToPlayerFromDevices by rememberSaveable { mutableStateOf(false) }
    var importOpen by rememberSaveable { mutableStateOf(false) }
    var importLink by rememberSaveable { mutableStateOf("") }
    var importPage by rememberSaveable { mutableIntStateOf(0) }
    var showPlayer by rememberSaveable { mutableStateOf(false) }
    var picker by remember { mutableStateOf<List<Song>?>(null) }
    var editor by remember { mutableStateOf<PlaylistEdit?>(null) }
    var deleting by remember { mutableStateOf<LocalPlaylist?>(null) }
    var removingDownload by remember { mutableStateOf<DownloadGroup?>(null) }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val application = context.applicationContext
    val profile by account.profile.collectAsStateWithLifecycle()
    val authStatus by account.status.collectAsStateWithLifecycle()
    val connectState by connect.state.collectAsStateWithLifecycle()
    val visibleProfile = (profile as? AccountProfile.Ready)?.takeIf {
        authStatus != AndroidAccountStatus.Starting && (authStatus as? AndroidAccountStatus.SignedIn)?.userId == it.id
    }
    val controller = playerController.takeIf { visibleProfile != null }
    val library = account.library
    val recentSearches = remember(application) { RecentSearches(application) }
    var recentQueries by remember(recentSearches) { mutableStateOf(recentSearches.read()) }
    val preferences = remember(application) { PlaybackPreferences.get(application) }
    val settings by preferences.state.collectAsStateWithLifecycle()
    val networkState by network.state.collectAsStateWithLifecycle()
    val quality = settings.quality
    val loader = remember(application) { ArtworkLoader.get(application) }
    val streamCache = remember(application) { StreamCache.get(application) }
    val recordingAliases = remember(application) { RecordingAliases.get(application) }
    val aliases by recordingAliases.state.collectAsStateWithLifecycle()
    val playback = rememberPlayback(controller, autoplay = settings.autoplay && music != null, online = !networkState.offline)
    val loadedLibrary by library.state.collectAsStateWithLifecycle()
    val local = loadedLibrary?.takeIf { visibleProfile != null && it.accountId == visibleProfile.id }?.library
    val offline by downloads.state.collectAsStateWithLifecycle()
    val liked = remember(local?.favorites) { local?.favorites.orEmpty().map(Song::id).toSet() }
    val searchScroll = rememberLazyListState()
    val canSearch = music != null && !networkState.offline
    val visibleTabs = if (canSearch) Tab.entries else listOf(Tab.Home, Tab.Library)
    val hasDownloads = downloads.supported || offline.groups.isNotEmpty()
    var discovery by remember(music) { mutableStateOf<DiscoveryHome?>(null) }
    var discoveryFailed by remember(music) { mutableStateOf(false) }
    var discoveryAttempt by remember { mutableIntStateOf(0) }
    val showDiscovery = canSearch && tab != Tab.Library
    LaunchedEffect(music, showDiscovery, discoveryAttempt) {
        if (showDiscovery && music != null && discovery == null) {
            discoveryFailed = false
            try {
                discovery = music.discovery()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                discoveryFailed = true
            }
        }
    }
    val draftQuery = query.trim()
    val quickSearch = draftQuery != submittedQuery
    LaunchedEffect(canSearch, draftQuery, quickSearch, searchKind, searchAttempt) {
        if (!canSearch) return@LaunchedEffect
        onSearch(draftQuery.takeUnless { quickSearch && it.length < 2 }.orEmpty(), searchKind, quickSearch)
        searchScroll.scrollToItem(0)
    }
    LaunchedEffect(networkState.offline) {
        if (networkState.offline && (tab == Tab.Search || catalogPath.isNotEmpty())) {
            catalogPath = emptyList()
            if (tab == Tab.Search) tab = Tab.Home
        }
    }
    LaunchedEffect(visibleProfile) {
        if (visibleProfile == null) {
            collection = null
            openedDownload = null
            downloadReturnTab = null
            catalogPath = emptyList()
            showPlayer = false
            returnToPlayerFromDevices = false
            importOpen = false
            picker = null
            editor = null
            deleting = null
            removingDownload = null
        }
    }
    fun openImport(link: String) {
        showPlayer = false
        settingsOpen = false
        accountOpen = false
        updatesOpen = false
        devicesOpen = false
        tab = Tab.Library
        collection = null
        openedDownload = null
        downloadReturnTab = null
        catalogPath = emptyList()
        importLink = link
        importPage++
        importOpen = true
    }
    LaunchedEffect(pendingPlaylistShare, visibleProfile) {
        if (pendingPlaylistShare != null && playlistSources != null && visibleProfile != null) {
            openImport(pendingPlaylistShare)
            onShareOpened()
        }
    }
    fun openCatalog(entry: CatalogEntry) {
        if (!canSearch) return
        showPlayer = false
        settingsOpen = false
        accountOpen = false
        updatesOpen = false
        devicesOpen = false
        importOpen = false
        downloadReturnTab = null
        catalogPath = catalogPath + entry
    }
    fun closePage() {
        when {
            devicesOpen -> {
                devicesOpen = false
                showPlayer = returnToPlayerFromDevices
                returnToPlayerFromDevices = false
            }
            accountOpen -> accountOpen = false
            updatesOpen -> updatesOpen = false
            settingsOpen -> settingsOpen = false
            importOpen -> importOpen = false
            catalogPath.isNotEmpty() -> catalogPath = catalogPath.dropLast(1)
            openedDownload != null -> openedDownload = null
            collection == DOWNLOADS && downloadReturnTab != null -> {
                tab = downloadReturnTab?.takeIf { it in visibleTabs } ?: Tab.Home
                downloadReturnTab = null
                collection = null
                settingsOpen = true
            }
            else -> collection = null
        }
    }
    fun showDownload(id: String?) {
        showPlayer = false
        settingsOpen = false
        accountOpen = false
        updatesOpen = false
        devicesOpen = false
        importOpen = false
        tab = Tab.Library
        catalogPath = emptyList()
        collection = DOWNLOADS
        openedDownload = id
    }

    fun write(errorMessage: String = "Couldn’t save your library. Try again.", action: suspend () -> Unit) {
        val expected = visibleProfile ?: return
        scope.launch {
            try {
                if (account.readyProfile() != expected) return@launch
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, errorMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }
    fun updateDownloads(action: suspend () -> Unit) {
        write("Couldn’t update downloads. Try again.", action)
    }
    val downloadActions = DownloadActions(
        state = offline,
        quality = quality,
        supported = downloads.supported,
        canRequest = !networkState.offline,
        request = { group ->
            updateDownloads {
                downloads.request(group)
                showDownload(group.id)
            }
        },
        open = ::showDownload
    )
    val actions = LibraryActions(
        playable = { song ->
            controller != null && (canSearch || song.isLocal || recordingAlternatives(song.id, aliases).let { alternatives ->
                offline.savedQuality(song, quality, alternatives) != null ||
                    streamCache.savedQuality(song, quality, alternatives) != null
            })
        },
        toggleFavorite = { song -> write { library.toggleFavorite(song) } },
        addSongsToPlaylist = { songs -> picker = songs },
        enqueueSongs = { songs, next -> onEnqueueCollection(songs, quality, next) },
        downloads = downloadActions,
        openCatalog = if (canSearch) ::openCatalog else null,
        startRadio = if (canSearch && controller != null) ({ song -> onStartRadio(song, quality) }) else null,
        openTrackTarget = if (canSearch) ({ song -> openCatalog(song.catalogEntry().copy(kind = CatalogKind.TrackRelease)) })
            else null
    )

    OndaviTheme {
        AndroidWhatsNewPrompt()
        val playerOpen = showPlayer && controller != null
        OndaviPlayerExpansion(playerOpen, player = {
            if (controller != null) {
                NowPlayingScreen(
                    controller, playback, loader, liked, if (local != null) actions else null,
                    onOpenDevices = if (authStatus is AndroidAccountStatus.SignedIn) {
                        {
                            returnToPlayerFromDevices = true
                            showPlayer = false
                            devicesOpen = true
                        }
                    } else null,
                    active = playerOpen
                ) {
                    showPlayer = false
                }
            }
        }) {
            BackHandler(enabled = !playerOpen && (devicesOpen || accountOpen || updatesOpen || settingsOpen || importOpen ||
                collection != null || catalogPath.isNotEmpty())) {
                closePage()
            }
            Scaffold(
                containerColor = Color.Transparent,
                bottomBar = {
                    Column(Modifier.background(Brush.verticalGradient(listOf(Color.Transparent, OndaviColor.ink)))) {
                        if (connectState.remote != null) {
                            RemoteConnectMiniPlayer(connect) {
                                if (!devicesOpen) returnToPlayerFromDevices = false
                                devicesOpen = true
                            }
                        } else if (controller != null && playback.current != null) {
                            MiniPlayer(controller, playback, loader) { showPlayer = true }
                        }
                        OndaviNavigation(
                            visibleTabs.map { OndaviDestination(it.name, tabIcons.getValue(it)) },
                            visibleTabs.indexOf(tab).coerceAtLeast(0)
                        ) { index ->
                            tab = visibleTabs[index]
                            collection = null
                            openedDownload = null
                            downloadReturnTab = null
                            catalogPath = emptyList()
                            settingsOpen = false
                            accountOpen = false
                            updatesOpen = false
                            devicesOpen = false
                            returnToPlayerFromDevices = false
                            importOpen = false
                        }
                    }
                }
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    val snapshot = local
                    val opened = collection
                    val catalogEntry = catalogPath.lastOrNull()
                    val topLevel = catalogEntry == null && opened == null &&
                        !devicesOpen && !accountOpen && !updatesOpen && !settingsOpen && !importOpen
                    if (topLevel) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(
                                start = OndaviSpace.screen, end = OndaviSpace.medium, top = OndaviSpace.small
                            )
                                .heightIn(min = OndaviSpace.touch),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (tab == Tab.Home && music != null && networkState.offline) "Offline Home" else tab.name,
                                Modifier.weight(1f).semantics { heading() },
                                style = OndaviType.screen
                            )
                            if (tab != Tab.Library || snapshot == null) {
                                OndaviIconButton(openAudioIcon, "Open audio", onOpenFile, enabled = controller != null)
                            }
                            OndaviIconButton(accountIcon, "Account", {
                                devicesOpen = false
                                returnToPlayerFromDevices = false
                                accountOpen = true
                            })
                            OndaviIconButton(settingsIcon, "Settings", {
                                accountOpen = false
                                updatesOpen = false
                                devicesOpen = false
                                returnToPlayerFromDevices = false
                                settingsOpen = true
                            })
                        }
                    }
                    val destination = when {
                        devicesOpen -> "devices"
                        accountOpen -> "account"
                        updatesOpen -> "updates"
                        settingsOpen -> "settings"
                        visibleProfile == null -> "loading-profile"
                        importOpen && playlistSources != null && music != null -> "import"
                        catalogEntry != null -> catalogEntry
                        openedDownload != null -> "download:$openedDownload"
                        opened != null -> "library:$opened"
                        tab == Tab.Home && music != null && networkState.offline -> "offline-home"
                        else -> tab
                    }
                    Column(Modifier.weight(1f).fillMaxWidth().ondaviPageEntry(destination)) {
                        when {
                            devicesOpen -> ConnectScreen(connect, ::closePage, Modifier.weight(1f))
                            accountOpen -> AccountScreen(account, networkState.offline, ::closePage, Modifier.weight(1f))
                            updatesOpen -> AndroidUpdatesScreen(::closePage, Modifier.weight(1f), offline = networkState.offline)
                            settingsOpen -> PlaybackSettingsScreen(
                                settings, networkState, music != null, ::closePage,
                                { if (account.readyProfile() != null) preferences.setAutoplay(it) },
                                { if (account.readyProfile() != null) preferences.setQuality(it) },
                                network::setForcedOffline,
                                { accountOpen = true },
                                { updatesOpen = true },
                                onOpenDevices = if (authStatus is AndroidAccountStatus.SignedIn) {
                                    {
                                        returnToPlayerFromDevices = false
                                        devicesOpen = true
                                    }
                                } else null,
                                onOpenDownloads = if (hasDownloads && snapshot != null) {
                                    {
                                        val previousTab = tab
                                        showDownload(null)
                                        downloadReturnTab = previousTab
                                    }
                                } else null,
                                modifier = Modifier.weight(1f)
                            )
                            visibleProfile == null -> Column(Modifier.weight(1f).padding(OndaviSpace.screen)) {
                                if (profile == AccountProfile.Unavailable) {
                                    OndaviMessage("Couldn’t open your library.", "", DiscIcon, error = true,
                                        actionLabel = "Retry", onAction = account::retryProfile)
                                } else {
                                    OndaviSkeleton("Opening your library…")
                                }
                            }
                            importOpen && playlistSources != null && music != null -> key(importPage) {
                                PlaylistImportScreen(
                                    initialLink = importLink, online = canSearch, sources = playlistSources,
                                    search = { music.search(it, CatalogKind.Song) },
                                    createPlaylist = { name, songs ->
                                        if (account.readyProfile() != visibleProfile) {
                                            throw CancellationException("Account changed")
                                        }
                                        library.createPlaylist(name, songs)
                                    },
                                    onImported = { id ->
                                        importOpen = false
                                        collection = id
                                    },
                                    onBack = ::closePage,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            catalogEntry != null && canSearch && music != null &&
                                (catalogEntry.kind == CatalogKind.TrackRelease ||
                                    catalogEntry.kind == CatalogKind.Artist && catalogEntry.id.isBlank()) -> CatalogLinkLookup(
                                entry = catalogEntry,
                                music = music,
                                loader = loader,
                                onBack = ::closePage,
                                onResolve = { resolved, page ->
                                    if (catalogPath.lastOrNull() == catalogEntry) {
                                        if (catalogEntry.kind == CatalogKind.TrackRelease && page != null) {
                                            page.songs.firstOrNull { it.id == resolved.focusedTrackId }
                                                ?.let { recordingAliases.remember(catalogEntry.song(), it) }
                                        }
                                        focusedCatalogPage = page
                                        catalogPath = catalogPath.dropLast(1) + resolved
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            catalogEntry?.kind == CatalogKind.Song && canSearch && music != null -> TrackDetailsScreen(
                                original = catalogEntry.song(),
                                load = music::trackDetails,
                                favorites = liked,
                                loader = loader,
                                actions = actions,
                                onBack = ::closePage,
                                onPlay = { onPlay(it, quality) },
                                onPlayRelated = { songs, index -> onPlayCollection(songs, index, false, quality) },
                                modifier = Modifier.weight(1f)
                            )
                            opened == DOWNLOADS && catalogEntry == null -> DownloadsScreen(
                                state = offline,
                                canRequest = !networkState.offline,
                                group = offline.groups.firstOrNull { it.id == openedDownload },
                                playerReady = controller != null,
                                loader = loader,
                                onBack = ::closePage,
                                onOpen = { showDownload(it) },
                                onPaused = { enabled -> updateDownloads { downloads.setPaused(enabled) } },
                                onUnmeteredOnly = { enabled -> updateDownloads { downloads.setUnmeteredOnly(enabled) } },
                                onCancel = { group -> updateDownloads { downloads.cancel(group) } },
                                onRetry = { group -> updateDownloads { downloads.request(group) } },
                                onRemove = { removingDownload = it },
                                onPlay = onPlayCollection,
                                onOpenTrack = actions.openCatalog,
                                modifier = Modifier.weight(1f)
                            )
                            catalogEntry != null && canSearch && music != null -> CatalogDetails(
                                entry = catalogEntry,
                                load = { entry ->
                                    focusedCatalogPage?.takeIf {
                                        entry.focusedTrackId != null && it.entry.id == entry.id && it.entry.params == entry.params
                                    } ?: music.browse(entry)
                                },
                                saved = snapshot?.albums?.any { it.id == catalogEntry.id } == true,
                                canSave = snapshot != null,
                                liked = liked,
                                loader = loader,
                                actions = actions,
                                onBack = ::closePage,
                                onOpen = ::openCatalog,
                                onSave = { album, save -> write { library.setAlbumSaved(album, save) } },
                                onPlay = { songs, index, shuffle -> onPlayCollection(songs, index, shuffle, quality) },
                                onPlayArtist = if (controller == null) null else { artist, songs -> onPlayArtist(artist, songs, quality) },
                                onEnqueue = { onEnqueueCollection(it, quality, false) },
                                modifier = Modifier.weight(1f)
                            )
                            opened != null && snapshot != null -> LibraryCollection(
                                opened, snapshot, liked, loader, actions,
                                onBack = { collection = null },
                                onPlay = { songs, index, shuffle -> onPlayCollection(songs, index, shuffle, quality) },
                                onRename = { editor = PlaylistEdit(playlist = it) },
                                onDelete = { deleting = it },
                                onMove = { song, offset -> write { library.moveInPlaylist(opened, song, offset) } },
                                onRemove = { song -> write { library.removeFromPlaylist(opened, song) } },
                                modifier = Modifier.weight(1f)
                            )
                            tab == Tab.Search && canSearch -> CatalogSearch(
                                query, { query = it }, searchKind, { searchKind = it },
                                quality, preferences::setQuality, results, searching,
                                searchStatus, searchScroll, liked, loader, actions,
                                quick = quickSearch,
                                recents = recentQueries,
                                onClearRecents = {
                                    recentSearches.clear()
                                    recentQueries = emptyList()
                                },
                                onSearch = { term ->
                                    query = term
                                    submittedQuery = term.trim()
                                    recentQueries = recentSearches.add(term)
                                    searchAttempt++
                                },
                                onUseResult = { recentQueries = recentSearches.add(query) },
                                onPlay = { onPlay(it, quality) },
                                onPlaySongs = { songs, index -> onPlayCollection(songs, index, false, quality) },
                                onOpen = ::openCatalog,
                                loadCollection = music::browse,
                                savedAlbums = snapshot?.albums.orEmpty().mapTo(mutableSetOf(), CatalogEntry::id),
                                onSaveAlbum = if (snapshot == null) null else ({ album, save ->
                                    write { library.setAlbumSaved(album, save) }
                                }),
                                modifier = Modifier.weight(1f),
                                moods = discovery?.moods.orEmpty()
                            )
                            tab != Tab.Library && music != null && networkState.offline -> OfflineHome(
                                offline, networkState, snapshot?.history.orEmpty(), loader, actions, liked, controller != null,
                                onPlay = { songs, index -> onPlayCollection(songs, index, false, quality) },
                                onManage = { showDownload(null) },
                                onOpenGroup = { showDownload(it) },
                                onGoOnline = { network.setForcedOffline(false) },
                                modifier = Modifier.weight(1f)
                            )
                            snapshot == null -> OndaviSkeleton("Opening your library…", Modifier.weight(1f).padding(OndaviSpace.screen))
                            tab == Tab.Library -> LibraryIndex(
                                snapshot, loader, { collection = it }, hasDownloads,
                                if (music == null) null else { album ->
                                    if (canSearch) openCatalog(album)
                                    else {
                                        val group = offline.groups.firstOrNull {
                                            it.kind == DownloadKind.Album && it.sourceId == album.id &&
                                                offline.downloaded(it).isNotEmpty()
                                        }
                                        if (group != null) showDownload(group.id)
                                        else Toast.makeText(context, "This album isn’t available offline.", Toast.LENGTH_SHORT).show()
                                    }
                                }, { editor = PlaylistEdit() },
                                if (playlistSources == null) null else { { openImport("") } },
                                onOpenAudio = onOpenFile,
                                canOpenAudio = controller != null,
                                modifier = Modifier.weight(1f)
                            )
                            else -> HomeScreen(
                                snapshot, liked, loader, actions, { onPlay(it, quality) },
                                { songs, index -> onPlayCollection(songs, index, false, quality) }, { collection = it },
                                {
                                    if (canSearch) tab = Tab.Search else if (controller != null) onOpenFile()
                                },
                                canSearch, discovery, discoveryFailed, { discoveryAttempt++ }, Modifier.weight(1f),
                                canOpenAudio = controller != null
                            )
                        }
                    }
                    if (playbackStatus != null) {
                        Text(
                            playbackStatus, Modifier.padding(horizontal = OndaviSpace.screen, vertical = OndaviSpace.small),
                            color = OndaviColor.danger
                        )
                    }
                }
            }
        }

        picker?.let { songs ->
            PlaylistPicker(
                local?.playlists.orEmpty(),
                onClose = { picker = null },
                onNew = {
                    picker = null
                    editor = PlaylistEdit(songs = songs)
                },
                onChoose = { playlist ->
                    picker = null
                    write {
                        library.addToPlaylist(playlist.id, songs)
                        Toast.makeText(context, "In ${playlist.name}", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
        editor?.let { edit ->
            PlaylistEditor(edit.playlist, onClose = { editor = null }) { name ->
                editor = null
                write {
                    if (edit.playlist != null) {
                        library.renamePlaylist(edit.playlist.id, name)
                    } else {
                        val id = library.createPlaylist(name, edit.songs)
                        showPlayer = false
                        tab = Tab.Library
                        collection = id
                        openedDownload = null
                        downloadReturnTab = null
                        catalogPath = emptyList()
                    }
                }
            }
        }
        deleting?.let { playlist ->
            OndaviActionDialog(
                "Delete playlist?", { deleting = null }, "Delete",
                onConfirm = {
                    deleting = null
                    write {
                        library.deletePlaylist(playlist.id)
                        if (collection == playlist.id) collection = null
                    }
                },
                destructive = true
            ) { Text(playlist.name, style = OndaviType.body, color = OndaviColor.muted) }
        }
        removingDownload?.let { group ->
            OndaviActionDialog(
                "Remove download?", { removingDownload = null }, "Remove",
                onConfirm = {
                    removingDownload = null
                    updateDownloads {
                        downloads.remove(group)
                        openedDownload = null
                    }
                },
                destructive = true
            ) { Text(group.title, style = OndaviType.body, color = OndaviColor.muted) }
        }
    }
}

@Composable
private fun PlaylistPicker(
    playlists: List<LocalPlaylist>,
    onClose: () -> Unit,
    onNew: () -> Unit,
    onChoose: (LocalPlaylist) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(playlists, query) {
        playlists.filter { it.name.contains(query.trim(), ignoreCase = true) }
    }
    OndaviActionDialog("Add to playlist", onClose, "New playlist", onNew) {
        if (playlists.isEmpty()) {
            Text("You haven’t created a playlist yet.", style = OndaviType.body, color = OndaviColor.muted)
        } else {
            val keyboard = LocalSoftwareKeyboardController.current
            OndaviSearchField(query, { query = it }, { keyboard?.hide() }, label = "Search playlists")
            if (matches.isEmpty()) {
                Text("No matching playlists.", style = OndaviType.body, color = OndaviColor.muted)
            } else LazyColumn(Modifier.heightIn(max = OndaviSpace.pickerListMax)) {
                items(matches, key = LocalPlaylist::id) { playlist ->
                    OndaviMediaRow(
                        playlist.name, count(playlist.songs.size, "song"), { onChoose(playlist) },
                        artwork = { OndaviCover(null) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistEditor(playlist: LocalPlaylist?, onClose: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable(playlist?.id) { mutableStateOf(playlist?.name.orEmpty()) }
    val submit = { if (name.isNotBlank()) onSave(name.trim()) }
    OndaviActionDialog(
        if (playlist == null) "New playlist" else "Rename playlist",
        onClose, if (playlist == null) "Create" else "Save", submit, enabled = name.isNotBlank()
    ) {
        OutlinedTextField(
            value = name, onValueChange = { name = it.take(80) },
            label = { Text("Playlist name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            shape = OndaviShape.card,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() })
        )
    }
}
