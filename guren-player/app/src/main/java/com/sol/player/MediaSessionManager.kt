package com.sol.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Sessão de mídia de verdade (1.6.0) — o que faltava para o Sol Player
 * aparecer na tela de bloqueio como o Spotify.
 *
 * Sem MediaSession ativa, o Android trata a notificação como uma
 * notificação comum: sem player rico na tela de bloqueio, sem capa
 * grande, sem barra de progresso com seek. Com a sessão publicada
 * (metadados + capa + estado + ações) e o token ligado ao
 * Notification.MediaStyle, o sistema monta o cartão de mídia igual ao
 * dos prints: capa, título, artista, controles e progresso.
 */
object MediaSessionManager {

    private var session: MediaSession? = null
    private var appContext: Context? = null
    private var lastSongId: Long = -1L
    private var lastCover: Bitmap? = null
    private val handler = Handler(Looper.getMainLooper())

    /** Ações que o sistema pode oferecer na tela de bloqueio/fone. */
    const val ACTIONS: Long =
        PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP

    fun init(context: Context) {
        appContext = context.applicationContext
        ensureSession()
    }

    private fun ensureSession(): MediaSession? {
        val ctx = appContext ?: return null
        session?.let { return it }
        return try {
            val created = MediaSession(ctx, "SolPlayerSession")
            created.setCallback(object : MediaSession.Callback() {
                // 2.16.0: streaming aberto manda no som; comandos
                // externos vão para ele, não para a biblioteca.
                override fun onPlay() {
                    if (StreamControl.active) StreamControl.onPlay?.invoke()
                    else PlayerManager.resume()
                }
                override fun onPause() {
                    if (StreamControl.active) StreamControl.onPause?.invoke()
                    else PlayerManager.pause()
                }
                override fun onSkipToNext() {
                    if (StreamControl.active) StreamControl.onNext?.invoke()
                    else PlayerManager.next()
                }
                override fun onSkipToPrevious() {
                    if (StreamControl.active) StreamControl.onPrev?.invoke()
                    else PlayerManager.prev()
                }
                override fun onSeekTo(pos: Long) {
                    if (StreamControl.active) StreamControl.onSeek?.invoke(pos)
                    else PlayerManager.seekTo(pos.toInt())
                }
                override fun onStop() {
                    if (StreamControl.active) StreamControl.onStop?.invoke()
                    else PlayerManager.stop()
                }
            }, handler)
            created.setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            session = created
            created
        } catch (ignored: Throwable) {
            null
        }
    }

    fun token(): MediaSession.Token? = ensureSession()?.sessionToken

    fun isActive(): Boolean = try { session?.isActive == true } catch (ignored: Exception) { false }

    /**
     * Publica metadados + estado atuais. Chamado em play/pause/troca/
     * seek/velocidade/restauração. A capa (512px) carrega fora da UI e
     * republica quando pronta, sem bloquear a troca de música.
     */
    /** 2.16.0: publica o streaming na mesma sessão. */
    fun updateStream(
        title: String, artist: String, playing: Boolean,
        positionMs: Int, durationMs: Int,
        buffering: Boolean = false
    ) {
        val mediaSession = ensureSession() ?: return
        // 2.16.2: metadado do streaming não vaza para a
        // biblioteca — ao voltar, ela republica título/capa
        // mesmo se for a mesma música de antes do streaming.
        lastSongId = -1L
        lastCover = null
        try {
            mediaSession.isActive = true
            mediaSession.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                    .putString(
                        MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, artist
                    )
                    .putLong(
                        MediaMetadata.METADATA_KEY_DURATION,
                        durationMs.toLong().coerceAtLeast(0)
                    )
                    .build()
            )
            mediaSession.setPlaybackState(
                PlaybackState.Builder()
                    .setState(
                        when {
                            playing -> PlaybackState.STATE_PLAYING
                            // 2.16.2: carregando/retry com intenção
                            // de tocar é buffering, não pausa.
                            buffering -> PlaybackState.STATE_BUFFERING
                            else -> PlaybackState.STATE_PAUSED
                        },
                        positionMs.toLong().coerceAtLeast(0),
                        if (playing) 1f else 0f,
                        SystemClock.elapsedRealtime()
                    )
                    .setActions(ACTIONS)
                    .build()
            )
        } catch (ignored: Throwable) {
        }
    }

    fun update() {
        if (StreamControl.active) return
        val ctx = appContext ?: return
        val mediaSession = ensureSession() ?: return
        val song = PlayerManager.currentSong
        try {
            if (song == null) {
                mediaSession.isActive = false
                mediaSession.setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_STOPPED, 0, 0f)
                        .setActions(ACTIONS)
                        .build()
                )
                lastSongId = -1L
                lastCover = null
                return
            }
            mediaSession.isActive = true
            if (song.id != lastSongId) {
                lastSongId = song.id
                lastCover = null
                publishMetadata(song, null)
                val songId = song.id
                Thread {
                    val cover = try {
                        AlbumArtLoader.loadSync(ctx, song, 512)
                    } catch (ignored: Throwable) { null }
                    if (cover != null) {
                        handler.post {
                            if (PlayerManager.currentSong?.id == songId) {
                                lastCover = cover
                                publishMetadata(song, cover)
                                // Notificação pega a capa grande também.
                                NotificationHelper.refresh(ctx)
                            }
                        }
                    }
                }.apply { isDaemon = true }.start()
            } else if (lastCover != null) {
                publishMetadata(song, lastCover)
            }
            publishState()
        } catch (ignored: Throwable) {
        }
    }

    private fun publishMetadata(song: Song, cover: Bitmap?) {
        val mediaSession = session ?: return
        try {
            val builder = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, song.title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, song.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, song.artist)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, song.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, song.album)
                .putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, song.artist)
                .putLong(
                    MediaMetadata.METADATA_KEY_DURATION,
                    PlayerManager.duration().toLong().coerceAtLeast(song.duration)
                )
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, song.id.toString())
            if (cover != null) {
                builder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover)
                builder.putBitmap(MediaMetadata.METADATA_KEY_ART, cover)
                builder.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, cover)
            }
            mediaSession.setMetadata(builder.build())
        } catch (ignored: Throwable) {
        }
    }

    private fun publishState() {
        val mediaSession = session ?: return
        try {
            val playing = PlayerManager.isPlaying
            // 2.16.2: preparando/retry com intenção de tocar é
            // buffering; preparando pausado continua pausa.
            val state = when {
                playing -> PlaybackState.STATE_PLAYING
                PlayerManager.showPauseIcon ->
                    PlaybackState.STATE_BUFFERING
                else -> PlaybackState.STATE_PAUSED
            }
            val speed = if (playing) PlayerManager.playbackSpeed else 0f
            mediaSession.setPlaybackState(
                PlaybackState.Builder()
                    .setState(
                        state,
                        PlayerManager.currentPosition().toLong(),
                        speed,
                        SystemClock.elapsedRealtime()
                    )
                    .setActions(ACTIONS)
                    .setActiveQueueItemId(PlayerManager.currentIndex.toLong())
                    .build()
            )
        } catch (ignored: Throwable) {
        }
    }

    /** Parou de vez: sessão inativa, sem fantasma na tela de bloqueio. */
    fun deactivate() {
        // 2.16.2: com streaming aberto a sessão é dele; parar a
        // biblioteca não apaga os controles do streaming.
        if (StreamControl.active) return
        try {
            session?.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_STOPPED, 0, 0f)
                    .setActions(ACTIONS)
                    .build()
            )
            session?.isActive = false
        } catch (ignored: Throwable) {
        }
        lastSongId = -1L
        lastCover = null
    }

    fun release() {
        deactivate()
        try { session?.release() } catch (ignored: Throwable) { }
        session = null
    }
}
