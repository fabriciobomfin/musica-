package com.sol.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Fundo com foto (2.12.0, itens 1+2+3 do vídeo do Lark Player):
 * foto da galeria como fundo do aplicativo inteiro, opacidade
 * ajustável e modo Holofote (foto concentrada no centro, bordas
 * escurecidas com vinheta suave).
 *
 * A foto escolhida é COPIADA para o armazenamento interno
 * (filesDir/wallpapers/<id>.jpg), reduzida para resolução de tela:
 * o fundo nunca depende da URI da galeria, que pode sumir. O id
 * entra na aparência, nos temas salvos e no backup (com os bytes
 * da imagem, para restaurar em outro celular). Foto corrompida ou
 * arquivo sumido = fundo normal do tema, com registro no Último
 * log; nunca fecha o app.
 */

/** Lógica pura do fundo com foto (testável na JVM). */
object WallpaperOps {

    /** Maior lado da foto guardada: resolução de tela, sem peso morto. */
    const val MAX_SIDE_PX = 1440

    /** Id seguro de arquivo: só letras, números, hífen e sublinhado. */
    fun sanitizeId(raw: String?): String =
        (raw ?: "").trim().filter {
            it.isLetterOrDigit() || it == '-' || it == '_'
        }.take(64)

    /** Alfa (0..255) da foto para a opacidade escolhida em %. */
    fun photoAlpha(opacityPercent: Int): Int =
        (opacityPercent.coerceIn(0, 100) * 255 / 100)

    /**
     * Alfa do véu de legibilidade sobre a foto. Texto direto sobre
     * o fundo (saudação, títulos de seção) precisa continuar
     * legível mesmo com a foto forte: quanto mais opaca a foto,
     * mais véu da cor do fundo por cima. Foto apagada quase não
     * pede véu. Puro/testável.
     */
    fun veilAlpha(opacityPercent: Int): Int {
        val f = opacityPercent.coerceIn(0, 100) / 100f
        return (30 + 105 * f).toInt().coerceIn(0, 200)
    }

    /**
     * Holofote: alfa da vinheta nas bordas (centro transparente).
     * Com a foto fraca a vinheta também enfraquece, para não
     * escurecer um fundo que já está apagado.
     */
    fun spotlightEdgeAlpha(opacityPercent: Int): Int {
        val f = opacityPercent.coerceIn(0, 100) / 100f
        return (90 + 140 * f).toInt().coerceIn(0, 235)
    }

    /** inSampleSize (potência de 2) para caber no maior lado. */
    fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        if (width <= 0 || height <= 0 || maxSide <= 0) return 1
        var sample = 1
        var w = width
        var h = height
        while (max(w, h) / 2 >= maxSide) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample
    }

    /** Tamanho final mantendo proporção, maior lado <= [maxSide]. */
    fun scaledSize(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        val longest = max(width, height)
        if (longest <= maxSide) return width to height
        val f = maxSide.toFloat() / longest
        return max(1, (width * f).toInt()) to max(1, (height * f).toInt())
    }

    /**
     * Retângulo de origem do recorte central proporcional
     * (center-crop) da foto para preencher [dstW]x[dstH] sem
     * esticar — mesma regra intocável das capas.
     */
    fun centerCropSrc(
        srcW: Int, srcH: Int, dstW: Int, dstH: Int
    ): IntArray {
        if (srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0) {
            return intArrayOf(0, 0, max(1, srcW), max(1, srcH))
        }
        val srcRatio = srcW.toFloat() / srcH
        val dstRatio = dstW.toFloat() / dstH
        return if (srcRatio > dstRatio) {
            val w = (srcH * dstRatio).toInt().coerceIn(1, srcW)
            val left = (srcW - w) / 2
            intArrayOf(left, 0, left + w, srcH)
        } else {
            val h = (srcW / dstRatio).toInt().coerceIn(1, srcH)
            val top = (srcH - h) / 2
            intArrayOf(0, top, srcW, top + h)
        }
    }
}

/** Arquivos da foto de fundo no armazenamento interno. */
object WallpaperStore {

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sol-wallpaper").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    // Cache de um bitmap: o fundo é redesenhado em toda tela, mas
    // a foto decodificada é uma só por id+modificação.
    @Volatile
    private var cachedId: String = ""
    @Volatile
    private var cachedStamp: Long = -1L
    @Volatile
    private var cachedBitmap: Bitmap? = null
    @Volatile
    private var loggedMissingId: String = ""

    fun dir(context: Context): File =
        File(context.applicationContext.filesDir, "wallpapers")

    fun fileFor(context: Context, id: String): File? {
        val safe = WallpaperOps.sanitizeId(id)
        if (safe.isBlank()) return null
        return File(dir(context), "$safe.jpg")
    }

    fun exists(context: Context, id: String): Boolean =
        fileFor(context, id)?.let { it.isFile && it.length() > 0 } == true

    /**
     * Bitmap da foto (cacheado). Null se não há foto, o arquivo
     * sumiu ou está corrompido — quem chama cai no fundo do tema.
     * A falha é registrada uma vez por id no Último log.
     */
    fun bitmap(context: Context, id: String): Bitmap? {
        val safe = WallpaperOps.sanitizeId(id)
        if (safe.isBlank()) return null
        val file = fileFor(context, safe) ?: return null
        val stamp = try {
            if (file.isFile) file.lastModified() * 31 + file.length() else -1L
        } catch (ignored: Throwable) {
            -1L
        }
        if (stamp < 0) {
            logMissingOnce(safe, "arquivo da foto de fundo não encontrado")
            return null
        }
        if (safe == cachedId && stamp == cachedStamp) {
            cachedBitmap?.let { if (!it.isRecycled) return it }
        }
        val decoded = try {
            BitmapFactory.decodeFile(file.absolutePath)
        } catch (ignored: Throwable) {
            null
        }
        if (decoded == null) {
            logMissingOnce(safe, "foto de fundo corrompida, ignorada")
            return null
        }
        cachedId = safe
        cachedStamp = stamp
        cachedBitmap = decoded
        if (loggedMissingId == safe) loggedMissingId = ""
        return decoded
    }

    private fun logMissingOnce(id: String, reason: String) {
        if (loggedMissingId == id) return
        loggedMissingId = id
        try {
            DownloadLog.log(
                "Fundo com foto: $reason ($id). " +
                    "Usando o fundo normal do tema."
            )
        } catch (ignored: Throwable) { }
    }

    /**
     * Importa a foto escolhida em segundo plano: decodifica com
     * amostragem, corrige a rotação EXIF, reduz para resolução de
     * tela e grava JPEG no armazenamento interno. [onDone] recebe
     * o id novo (ou null em falha) na thread principal.
     */
    fun importAsync(
        context: Context,
        uri: Uri,
        onDone: (String?) -> Unit
    ) {
        val appCtx = context.applicationContext
        executor.execute {
            val id = try {
                importNow(appCtx, uri)
            } catch (t: Throwable) {
                try {
                    DownloadLog.log(
                        "Fundo com foto: não consegui importar a " +
                            "foto (${t.javaClass.simpleName})."
                    )
                } catch (ignored: Throwable) { }
                null
            }
            mainHandler.post { onDone(id) }
        }
    }

    private fun importNow(context: Context, uri: Uri): String? {
        val resolver = context.contentResolver
        // 1) Medidas sem decodificar tudo.
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        resolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // 2) Rotação EXIF (foto deitada da câmera).
        var rotation = 0
        try {
            resolver.openInputStream(uri)?.use { input ->
                val exif = ExifInterface(input)
                rotation = when (
                    exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                ) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }
        } catch (ignored: Throwable) { }

        // 3) Decodifica já reduzida e ajusta o tamanho final.
        val options = BitmapFactory.Options().apply {
            inSampleSize = WallpaperOps.sampleSize(
                bounds.outWidth, bounds.outHeight,
                WallpaperOps.MAX_SIDE_PX
            )
        }
        var bitmap = resolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        } ?: return null
        if (rotation != 0) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
            )
            if (rotated !== bitmap) bitmap.recycle()
            bitmap = rotated
        }
        val (targetW, targetH) = WallpaperOps.scaledSize(
            bitmap.width, bitmap.height, WallpaperOps.MAX_SIDE_PX
        )
        if (targetW != bitmap.width || targetH != bitmap.height) {
            val scaled = Bitmap.createScaledBitmap(
                bitmap, targetW, targetH, true
            )
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }

        // 4) Grava com id único; quem chama troca a aparência e a
        // limpeza (prune) apaga a foto antiga sem uso.
        val id = "wp_" + System.currentTimeMillis().toString(36) +
            "_" + (Math.random() * 1_000_000).toInt().toString(36)
        val dir = dir(context)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "$id.jpg")
        FileOutputStream(file).use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)) {
                file.delete()
                return null
            }
        }
        bitmap.recycle()
        return id
    }

    /** Bytes da foto em Base64 para o backup (null se não houver). */
    fun base64Of(context: Context, id: String): String? {
        val file = fileFor(context, id) ?: return null
        return try {
            if (!file.isFile || file.length() == 0L ||
                file.length() > 900_000L
            ) {
                null
            } else {
                Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
            }
        } catch (ignored: Throwable) {
            null
        }
    }

    /**
     * Restaura uma foto vinda do backup, se o arquivo ainda não
     * existir neste aparelho. Nunca sobrescreve foto local.
     */
    fun restoreBase64(context: Context, id: String, base64: String): Boolean {
        val file = fileFor(context, id) ?: return false
        if (file.isFile && file.length() > 0) return true
        return try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (bytes.isEmpty() || bytes.size > 1_200_000) return false
            // Só aceita se decodificar como imagem de verdade.
            val probe = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: return false
            probe.recycle()
            val dir = dir(context)
            if (!dir.exists()) dir.mkdirs()
            file.writeBytes(bytes)
            if (cachedId == WallpaperOps.sanitizeId(id)) {
                cachedId = ""
                cachedStamp = -1L
                cachedBitmap = null
            }
            true
        } catch (ignored: Throwable) {
            false
        }
    }

    /**
     * Apaga fotos que nenhum visual usa mais (atual, temas salvos
     * e visual anterior do desfazer). Chamado depois de trocar/
     * remover a foto e de excluir tema — nunca apaga a em uso.
     */
    fun prune(context: Context) {
        executor.execute {
            try {
                val keep = HashSet<String>()
                val current = AppearanceStore.load(context)
                if (current.hasWallpaper) keep.add(current.wallpaperId)
                AppThemeStore.savedThemes(context).forEach { theme ->
                    val a = theme.snapshot.appearance
                    if (a.hasWallpaper) keep.add(a.wallpaperId)
                }
                AppThemeStore.previousVisual(context)?.let { previous ->
                    val a = previous.snapshot.appearance
                    if (a.hasWallpaper) keep.add(a.wallpaperId)
                }
                val files = dir(context).listFiles() ?: return@execute
                for (file in files) {
                    val id = file.name.removeSuffix(".jpg")
                    if (id !in keep) file.delete()
                }
            } catch (ignored: Throwable) { }
        }
    }
}

/**
 * Seletor de foto sem permissão ampla: seletor de fotos do
 * sistema (Android 13+) ou documento de imagem (anteriores).
 * A tela que abre a Personalização encaminha o resultado para
 * [handleResult]; o callback pendente vive aqui porque a
 * Personalização é um diálogo sobre a atividade.
 */
object WallpaperPicker {

    const val REQUEST_CODE = 4711

    @Volatile
    private var pending: ((Uri?) -> Unit)? = null

    fun pick(activity: Activity, onPicked: (Uri?) -> Unit) {
        pending = onPicked
        val intent = if (Build.VERSION.SDK_INT >= 33) {
            Intent("android.provider.action.PICK_IMAGES").apply {
                type = "image/*"
            }
        } else {
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }
        }
        try {
            activity.startActivityForResult(intent, REQUEST_CODE)
        } catch (ignored: Throwable) {
            // Aparelho sem seletor: tenta o documento genérico.
            try {
                activity.startActivityForResult(
                    Intent(Intent.ACTION_GET_CONTENT).apply {
                        type = "image/*"
                    },
                    REQUEST_CODE
                )
            } catch (ignored2: Throwable) {
                pending = null
                onPicked(null)
            }
        }
    }

    /** true se o resultado era do seletor de foto de fundo. */
    fun handleResult(
        requestCode: Int, resultCode: Int, data: Intent?
    ): Boolean {
        if (requestCode != REQUEST_CODE) return false
        val callback = pending
        pending = null
        callback?.invoke(
            if (resultCode == Activity.RESULT_OK) data?.data else null
        )
        return true
    }
}

/**
 * Fundo com foto: base do tema embaixo, foto em recorte central
 * proporcional com a opacidade escolhida, véu de legibilidade em
 * degradê vertical e, no Holofote, vinheta radial que escurece
 * as bordas e concentra a foto atrás da área central.
 *
 * Desenha só o fundo (a lista rola por cima sem redesenhar a
 * foto a cada frame) e reutiliza os Paints/shaders por tamanho.
 */
class WallpaperDrawable(
    private val base: Drawable,
    private val bitmap: Bitmap,
    private val opacityPercent: Int,
    private val spotlight: Boolean,
    private val veilColor: Int,
    /** Fator extra (player Imersivo: paleta manda, foto sussurra). */
    private val strength: Float = 1f
) : Drawable() {

    private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        isAntiAlias = true
    }
    private val veilPaint = Paint()
    private val spotPaint = Paint()
    private var shaderW = -1
    private var shaderH = -1
    private val srcRect = Rect()
    private val dstRect = Rect()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        base.bounds = bounds
        shaderW = -1
        shaderH = -1
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        base.bounds = b
        base.draw(canvas)
        if (bitmap.isRecycled) return

        val alpha = (WallpaperOps.photoAlpha(opacityPercent) *
            strength).toInt().coerceIn(0, 255)
        if (alpha <= 0) return
        val crop = WallpaperOps.centerCropSrc(
            bitmap.width, bitmap.height, b.width(), b.height()
        )
        srcRect.set(crop[0], crop[1], crop[2], crop[3])
        dstRect.set(b)
        photoPaint.alpha = alpha
        canvas.drawBitmap(bitmap, srcRect, dstRect, photoPaint)

        prepareShaders(b)
        // Véu de legibilidade: mais forte no topo e no rodapé,
        // onde moram cabeçalho, barra inferior e mini player.
        canvas.drawRect(b, veilPaint)
        if (spotlight) {
            canvas.drawRect(b, spotPaint)
        }
    }

    private fun prepareShaders(b: Rect) {
        if (shaderW == b.width() && shaderH == b.height()) return
        shaderW = b.width()
        shaderH = b.height()
        val veil = (WallpaperOps.veilAlpha(opacityPercent) *
            strength).toInt().coerceIn(0, 255)
        val veilRgb = veilColor and 0x00FFFFFF
        veilPaint.shader = LinearGradient(
            b.left.toFloat(), b.top.toFloat(),
            b.left.toFloat(), b.bottom.toFloat(),
            intArrayOf(
                (veil shl 24) or veilRgb,
                ((veil * 55 / 100) shl 24) or veilRgb,
                (veil shl 24) or veilRgb
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        val edge = (WallpaperOps.spotlightEdgeAlpha(opacityPercent) *
            strength).toInt().coerceIn(0, 255)
        // Holofote: centro limpo atrás da lista, bordas na cor do
        // fundo — a foto vira um foco de luz atrás do conteúdo.
        spotPaint.shader = RadialGradient(
            b.centerX().toFloat(), b.centerY().toFloat(),
            max(b.width(), b.height()) * 0.72f,
            intArrayOf(
                0x00000000,
                ((edge * 35 / 100) shl 24) or veilRgb,
                (edge shl 24) or veilRgb
            ),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun setAlpha(alpha: Int) {
        base.alpha = alpha
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        base.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int =
        android.graphics.PixelFormat.OPAQUE

    /** Opacidade efetiva 0..1 (prévia/testes). */
    val effectiveOpacity: Float
        get() = min(1f, opacityPercent.coerceIn(0, 100) / 100f * strength)
}
