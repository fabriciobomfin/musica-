package com.sol.player

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Temas do Fabricio (2.5.0): só os temas que ele salvou.
 *
 * Sem temas prontos: o objetivo é guardar a personalização que
 * ele fez e voltar a ela com um toque. A prévia é renderizada
 * na hora a partir das opções salvas, com selo no tema em uso.
 */
object ThemesUi {

    fun show(
        activity: Activity,
        onApplied: () -> Unit = {},
        onClose: () -> Unit = onApplied
    ) {
        showInternal(activity, anchorName = null, onApplied, onClose)
    }

    private fun showInternal(
        activity: Activity,
        anchorName: String?,
        onApplied: () -> Unit,
        onClose: () -> Unit
    ) {
        lateinit var screen: SettingsUi.Screen
        var reopening = false

        fun toast(text: String) {
            Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
        }

        fun rebuild(anchor: String? = null) {
            val scrollY = screen.scroll.scrollY
            val anchorTop = anchor?.let {
                SettingsUi.findRowTop(screen.content, it)
            }
            buildContent(activity, screen.content, ::toast,
                onApplied = onApplied,
                reopen = { name ->
                    reopening = true
                    screen.dialog.dismiss()
                    showInternal(activity, name, onApplied, onClose)
                },
                rebuild = { name -> rebuild(name) }
            )
            SettingsUi.restoreScroll(screen, scrollY, anchor, anchorTop)
        }

        screen = SettingsUi.fullScreen(
            activity, ThemeGalleryLabels.TITLE,
            ThemeGalleryLabels.SUBTITLE,
            trailingIconRes = R.drawable.ic_palette,
            titleSizeSp = 27f
        ) {
            if (!reopening) onClose()
        }
        buildContent(activity, screen.content, ::toast,
            onApplied = onApplied,
            reopen = { name ->
                reopening = true
                screen.dialog.dismiss()
                showInternal(activity, name, onApplied, onClose)
            },
            rebuild = { name -> rebuild(name) }
        )
        if (anchorName != null) {
            SettingsUi.restoreScroll(screen, 0, anchorName, null)
            // Rola até o tema aplicado, sem salto para o topo.
            screen.scroll.post {
                val top = SettingsUi.findRowTop(screen.content, anchorName)
                if (top != null) {
                    screen.scroll.scrollTo(
                        0, (top - SolTheme.dp(activity, 80))
                            .coerceAtLeast(0)
                    )
                }
            }
        }
    }

    private fun buildContent(
        activity: Activity,
        content: LinearLayout,
        toast: (String) -> Unit,
        onApplied: () -> Unit,
        reopen: (String?) -> Unit,
        rebuild: (String?) -> Unit
    ) {
        content.removeAllViews()
        val current = AppThemeStore.currentSnapshot(activity)
        val activeId = AppThemeStore.activeId(activity)
        val saved = AppThemeStore.savedThemes(activity)

        fun doApply(name: String, snapshot: ThemeSnapshot, id: String) {
            val previous = AppThemeStore.PreviousVisual(
                snapshot = AppThemeStore.currentSnapshot(activity),
                activeId = AppThemeStore.activeId(activity),
                label = AppThemeStore.currentLabel(activity)
            )
            try {
                AppThemeStore.applySnapshot(activity, snapshot, id)
                AppThemeStore.savePreviousVisual(activity, previous)
                toast("Tema aplicado: $name 🎨")
                onApplied()
                reopen(name)
            } catch (e: Throwable) {
                // Rede de segurança: volta ao visual anterior e
                // registra, em vez de fechar o app.
                try {
                    DownloadLog.init(activity.applicationContext)
                    DownloadLog.begin("Aplicar tema: $name")
                    DownloadLog.log(
                        "Falha ao aplicar tema, visual anterior " +
                            "restaurado: ${e.javaClass.simpleName} " +
                            (e.message ?: "")
                    )
                } catch (ignored: Throwable) { }
                try {
                    AppThemeStore.applySnapshot(
                        activity, previous.snapshot, previous.activeId
                    )
                } catch (ignored: Throwable) { }
                toast(
                    "Não consegui aplicar esse tema; voltei ao " +
                        "visual anterior. Detalhes no Último log."
                )
                rebuild(name)
            }
        }

        fun requestApply(
            name: String, snapshot: ThemeSnapshot, id: String
        ) {
            val now = AppThemeStore.currentSnapshot(activity)
            if (now.sameVisualAs(snapshot)) {
                toast("Esse tema já está em uso 🎨")
                return
            }
            if (AppThemeStore.hasUnsavedCustom(activity)) {
                AlertDialog.Builder(activity)
                    .setTitle("Salvar seu visual antes?")
                    .setMessage(
                        "Seu visual atual ainda não está salvo num " +
                            "tema. Quer salvar antes de aplicar " +
                            "\"$name\"? De qualquer jeito, dá para " +
                            "voltar ao visual anterior aqui na galeria."
                    )
                    .setPositiveButton("Salvar e aplicar") { _, _ ->
                        showSaveDialog(activity, toast) { savedOk ->
                            if (savedOk) doApply(name, snapshot, id)
                        }
                    }
                    .setNeutralButton("Aplicar sem salvar") { _, _ ->
                        doApply(name, snapshot, id)
                    }
                    .setNegativeButton("Cancelar", null)
                    .showMotion()
            } else {
                doApply(name, snapshot, id)
            }
        }

        // 2.3.0: sem cartão "Em uso agora" no topo, como na
        // ilustração — a galeria é a protagonista e o selo verde
        // marca o tema em uso. Atualizar/desfazer só aparecem
        // quando existem, numa linha compacta de ações.
        val activeSaved = saved.firstOrNull { it.id == activeId }
        val previous = AppThemeStore.previousVisual(activity)
        val canUpdate = activeSaved != null &&
            !current.sameVisualAs(activeSaved.snapshot)
        val canUndo = previous != null &&
            !current.sameVisualAs(previous.snapshot)
        if (canUpdate || canUndo) {
            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(activity, 14) }
            }
            if (canUpdate && activeSaved != null) {
                actions.addView(
                    SolTheme.secondaryButton(
                        activity,
                        "Atualizar \"${activeSaved.name}\"",
                        accentText = true
                    ) {
                        AppThemeStore.saveThemes(
                            activity,
                            AppThemes.update(
                                AppThemeStore.savedThemes(activity),
                                activeSaved.id,
                                AppThemeStore.currentSnapshot(activity),
                                System.currentTimeMillis()
                            )
                        )
                        toast("Tema \"${activeSaved.name}\" atualizado 🎨")
                        rebuild(activeSaved.name)
                    },
                    LinearLayout.LayoutParams(
                        0, SolTheme.dp(activity, 48), 1f
                    ).apply {
                        if (canUndo) marginEnd = SolTheme.dp(activity, 8)
                    }
                )
            }
            if (canUndo && previous != null) {
                actions.addView(
                    SolTheme.secondaryButton(
                        activity, "Desfazer troca"
                    ) {
                        doApply(
                            previous.label.ifBlank { "Visual anterior" },
                            previous.snapshot, previous.activeId
                        )
                    },
                    LinearLayout.LayoutParams(
                        0, SolTheme.dp(activity, 48), 1f
                    )
                )
            }
            actions.addView(HelpUi.button(activity, "temas_app"))
            content.addView(actions)
        }

        fun sectionHeader(
            title: String, trailing: String?,
            helpKey: String? = null,
            onTrailing: (() -> Unit)? = null
        ) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    SolTheme.dp(activity, 2), SolTheme.dp(activity, 24),
                    SolTheme.dp(activity, 2), SolTheme.dp(activity, 12)
                )
                tag = title
            }
            row.addView(
                SolTheme.title(activity, title, 20f),
                LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            )
            if (helpKey != null) {
                row.addView(HelpUi.button(activity, helpKey))
            }
            if (trailing != null) {
                row.addView(
                    TextView(activity).apply {
                        text = trailing
                        textSize = 14f
                        includeFontPadding = false
                        gravity = Gravity.CENTER
                        setTextColor(
                            if (onTrailing != null) SolTheme.accent
                            else SolTheme.textSecondary
                        )
                        if (onTrailing != null) {
                            typeface = Typeface.create(
                                Typeface.DEFAULT, Typeface.BOLD
                            )
                            isClickable = true
                            isFocusable = true
                            contentDescription = trailing
                            setPadding(
                                SolTheme.dp(activity, 10),
                                SolTheme.dp(activity, 10),
                                SolTheme.dp(activity, 2),
                                SolTheme.dp(activity, 10)
                            )
                            setOnClickListener { onTrailing() }
                        }
                    }
                )
            }
            content.addView(row)
        }

        fun savedCell(theme: SavedTheme): ThemeCell = ThemeCell(
            name = theme.name,
            snapshot = theme.snapshot,
            inUse = current.sameVisualAs(theme.snapshot),
            altered = activeId == theme.id &&
                !current.sameVisualAs(theme.snapshot),
            custom = true,
            onTap = { requestApply(theme.name, theme.snapshot, theme.id) },
            onMenu = {
                showCustomMenu(
                    activity, theme, toast,
                    requestApply = { n, snap, i ->
                        requestApply(n, snap, i)
                    },
                    rebuild = rebuild
                )
            }
        )

        // 2.6.2: Temas abre direto na grade completa (2 colunas,
        // rolagem vertical) com todos os temas salvos de uma vez,
        // sem fileira horizontal para arrastar nem etapa extra.
        // Cartão tracejado de salvar é a primeira célula.
        sectionHeader(
            ThemeGalleryLabels.MY_THEMES,
            null,
            helpKey = if (canUpdate || canUndo) null else "temas_app"
        )
        content.addView(
            themeGrid(
                activity,
                listOf<ThemeCell?>(null) + saved.map { savedCell(it) },
                tall = true,
                onSave = {
                    showSaveDialog(activity, toast) { rebuild(null) }
                }
            )
        )
        if (saved.isEmpty()) {
            content.addView(
                SolTheme.caption(
                    activity,
                    "Monte seu visual nas opções de aparência e " +
                        "salve aqui com o nome que quiser.",
                    13f
                ).apply {
                    setPadding(
                        SolTheme.dp(activity, 2),
                        SolTheme.dp(activity, 10),
                        SolTheme.dp(activity, 2), 0
                    )
                    setLineSpacing(0f, 1.25f)
                }
            )
        }

        // 2.5.0: sem temas prontos. Temas é só salvar a
        // personalização dele e voltar a ela com um toque.
        content.addView(
            SolTheme.caption(
                activity,
                "Toque num tema seu para aplicar no aplicativo " +
                    "inteiro. Segure para atualizar, renomear, " +
                    "duplicar ou excluir.",
                13f
            ).apply {
                setPadding(
                    SolTheme.dp(activity, 2), SolTheme.dp(activity, 12),
                    SolTheme.dp(activity, 2), 0
                )
                setLineSpacing(0f, 1.25f)
            }
        )
    }

    // ------------------------------------------------------------ diálogos

    private fun showSaveDialog(
        activity: Activity,
        toast: (String) -> Unit,
        onDone: (Boolean) -> Unit
    ) {
        val themes = AppThemeStore.savedThemes(activity)
        if (themes.size >= AppThemes.MAX_SAVED) {
            AlertDialog.Builder(activity)
                .setTitle("Limite de temas")
                .setMessage(
                    "Você já tem ${AppThemes.MAX_SAVED} temas " +
                        "salvos. Exclua um tema que não usa mais " +
                        "para salvar outro."
                )
                .setPositiveButton("Entendi", null)
                .showMotion()
            onDone(false)
            return
        }
        val input = SolTheme.input(activity, "Nome do meu tema")
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                SolTheme.dp(activity, 20), SolTheme.dp(activity, 8),
                SolTheme.dp(activity, 20), 0
            )
            addView(input)
        }
        AlertDialog.Builder(activity)
            .setTitle("Salvar meu tema")
            .setMessage(
                "Guarda o visual atual do app inteiro com esse nome."
            )
            .setView(wrap)
            .setPositiveButton("Salvar") { _, _ ->
                val name = AppThemes.cleanName(input.text.toString())
                if (name.isBlank()) {
                    toast("Dê um nome para o tema 🎨")
                    onDone(false)
                    return@setPositiveButton
                }
                val existing = AppThemeStore.savedThemes(activity)
                    .firstOrNull {
                        it.name.equals(name, ignoreCase = true)
                    }
                if (existing != null) {
                    AlertDialog.Builder(activity)
                        .setTitle("Já existe um tema com esse nome")
                        .setMessage(
                            "\"${existing.name}\" já está salvo. " +
                                "Substituir o visual dele pelo atual, " +
                                "ou salvar como um tema novo?"
                        )
                        .setPositiveButton("Substituir") { _, _ ->
                            AppThemeStore.saveThemes(
                                activity,
                                AppThemes.update(
                                    AppThemeStore.savedThemes(activity),
                                    existing.id,
                                    AppThemeStore.currentSnapshot(activity),
                                    System.currentTimeMillis()
                                )
                            )
                            AppThemeStore.setActiveId(
                                activity, existing.id
                            )
                            toast("Tema \"${existing.name}\" atualizado 🎨")
                            onDone(true)
                        }
                        .setNeutralButton("Salvar como novo") { _, _ ->
                            onDone(saveNewTheme(activity, name, toast))
                        }
                        .setNegativeButton("Cancelar") { _, _ ->
                            onDone(false)
                        }
                        .showMotion()
                } else {
                    onDone(saveNewTheme(activity, name, toast))
                }
            }
            .setNegativeButton("Cancelar") { _, _ -> onDone(false) }
            .showMotion()
    }

    private fun saveNewTheme(
        activity: Activity, name: String, toast: (String) -> Unit
    ): Boolean {
        val themes = AppThemeStore.savedThemes(activity)
        val theme = SavedTheme(
            id = "tema_" + System.currentTimeMillis(),
            name = AppThemes.uniqueName(themes, name),
            snapshot = AppThemeStore.currentSnapshot(activity),
            updatedAtMs = System.currentTimeMillis()
        )
        val updated = AppThemes.add(themes, theme)
        if (updated == null) {
            toast(
                "Limite de ${AppThemes.MAX_SAVED} temas salvos " +
                    "atingido 🎨"
            )
            return false
        }
        AppThemeStore.saveThemes(activity, updated)
        AppThemeStore.setActiveId(activity, theme.id)
        toast("Tema \"${theme.name}\" salvo 🎨")
        return true
    }

    private fun showCustomMenu(
        activity: Activity,
        theme: SavedTheme,
        toast: (String) -> Unit,
        requestApply: (String, ThemeSnapshot, String) -> Unit,
        rebuild: (String?) -> Unit
    ) {
        val items = arrayOf(
            "Aplicar tema",
            "Atualizar com o visual atual",
            "Renomear",
            "Duplicar",
            "Excluir"
        )
        AlertDialog.Builder(activity)
            .setTitle(theme.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> requestApply(theme.name, theme.snapshot, theme.id)
                    1 -> {
                        AppThemeStore.saveThemes(
                            activity,
                            AppThemes.update(
                                AppThemeStore.savedThemes(activity),
                                theme.id,
                                AppThemeStore.currentSnapshot(activity),
                                System.currentTimeMillis()
                            )
                        )
                        AppThemeStore.setActiveId(activity, theme.id)
                        toast("Tema \"${theme.name}\" atualizado 🎨")
                        rebuild(theme.name)
                    }
                    2 -> showRenameDialog(activity, theme, toast, rebuild)
                    3 -> {
                        val updated = AppThemes.duplicate(
                            AppThemeStore.savedThemes(activity),
                            theme.id,
                            "tema_" + System.currentTimeMillis(),
                            System.currentTimeMillis()
                        )
                        if (updated == null) {
                            toast(
                                "Limite de ${AppThemes.MAX_SAVED} " +
                                    "temas salvos atingido 🎨"
                            )
                        } else {
                            AppThemeStore.saveThemes(activity, updated)
                            toast("Tema duplicado 🎨")
                            rebuild(theme.name)
                        }
                    }
                    else -> {
                        AlertDialog.Builder(activity)
                            .setTitle("Excluir \"${theme.name}\"?")
                            .setMessage(
                                "Só o tema salvo some. Suas músicas, " +
                                    "canais e o visual atual não mudam."
                            )
                            .setPositiveButton("Excluir") { _, _ ->
                                AppThemeStore.saveThemes(
                                    activity,
                                    AppThemes.delete(
                                        AppThemeStore.savedThemes(activity),
                                        theme.id
                                    )
                                )
                                if (AppThemeStore.activeId(activity) ==
                                    theme.id
                                ) {
                                    AppThemeStore.setActiveId(activity, "")
                                }
                                // Foto só daquele tema sai do disco.
                                WallpaperStore.prune(activity)
                                toast("Tema excluído 🎨")
                                rebuild(null)
                            }
                            .setNegativeButton("Cancelar", null)
                            .showMotion()
                    }
                }
            }
            .showMotion()
    }

    private fun showRenameDialog(
        activity: Activity,
        theme: SavedTheme,
        toast: (String) -> Unit,
        rebuild: (String?) -> Unit
    ) {
        val input = SolTheme.input(activity, "Novo nome").apply {
            setText(theme.name)
            setSelection(theme.name.length)
        }
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                SolTheme.dp(activity, 20), SolTheme.dp(activity, 8),
                SolTheme.dp(activity, 20), 0
            )
            addView(input)
        }
        AlertDialog.Builder(activity)
            .setTitle("Renomear tema")
            .setView(wrap)
            .setPositiveButton("Renomear") { _, _ ->
                val name = AppThemes.cleanName(input.text.toString())
                if (name.isBlank()) {
                    toast("Dê um nome para o tema 🎨")
                    return@setPositiveButton
                }
                val renamed = AppThemes.rename(
                    AppThemeStore.savedThemes(activity), theme.id, name
                )
                AppThemeStore.saveThemes(activity, renamed)
                val finalName = renamed.firstOrNull { it.id == theme.id }
                    ?.name ?: name
                toast("Tema renomeado para \"$finalName\" 🎨")
                rebuild(finalName)
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    // ------------------------------------------------------------ grade

    private data class ThemeCell(
        val name: String,
        val snapshot: ThemeSnapshot,
        val inUse: Boolean,
        val altered: Boolean,
        val custom: Boolean,
        val onTap: () -> Unit,
        val onMenu: () -> Unit
    )

    private fun themeGrid(
        activity: Activity,
        cells: List<ThemeCell?>,
        tall: Boolean,
        onSave: (() -> Unit)?
    ): LinearLayout {
        val grid = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        var i = 0
        while (i < cells.size) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (col in 0 until 2) {
                val cell = cells.getOrNull(i + col)
                val view: View = when {
                    cell != null -> themeCellView(activity, cell, tall)
                    i + col < cells.size && onSave != null ->
                        saveThemeCell(activity, onSave)
                    else -> View(activity)
                }
                row.addView(
                    view,
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ).apply {
                        if (col == 1) marginStart = SolTheme.dp(activity, 14)
                    }
                )
            }
            grid.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (i > 0) topMargin = SolTheme.dp(activity, 18)
                }
            )
            i += 2
        }
        // 2.9.3: cartões de temas entram em cascata.
        Anim.staggerChildren(grid)
        return grid
    }

    /** Cartão tracejado "+ Salvar meu tema", como na ilustração. */
    private fun saveThemeCell(
        activity: Activity, onSave: () -> Unit
    ): LinearLayout {
        val cell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val box = FrameLayout(activity).apply {
            // 2.7.0: tracejado neutro (affordance de "adicionar"),
            // sem linha na cor do tema.
            background = SolTheme.dashed(
                activity,
                SolTheme.surface,
                16, SolTheme.withAlpha(SolTheme.textSecondary, 0x66)
            )
            isClickable = true
            isFocusable = true
            contentDescription = ThemeGalleryLabels.SAVE_MY_THEME
            setOnClickListener { onSave() }
            addView(
                LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    addView(
                        ImageView(activity).apply {
                            setImageResource(R.drawable.ic_plus)
                            setColorFilter(SolTheme.accent)
                        },
                        LinearLayout.LayoutParams(
                            SolTheme.dp(activity, 34),
                            SolTheme.dp(activity, 34)
                        )
                    )
                    addView(
                        TextView(activity).apply {
                            text = ThemeGalleryLabels.SAVE_MY_THEME
                            textSize = 14f
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            setTextColor(SolTheme.textPrimary)
                            typeface = Typeface.create(
                                Typeface.DEFAULT, Typeface.BOLD
                            )
                            setPadding(
                                SolTheme.dp(activity, 8),
                                SolTheme.dp(activity, 8),
                                SolTheme.dp(activity, 8), 0
                            )
                        }
                    )
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
        cell.addView(
            box,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, 252)
            )
        )
        cell.addView(
            TextView(activity).apply {
                text = "Novo tema"
                textSize = 14f
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(SolTheme.textPrimary)
                setPadding(0, SolTheme.dp(activity, 8), 0, 0)
            }
        )
        cell.addView(
            TextView(activity).apply {
                text = ThemeGalleryLabels.CUSTOM
                textSize = 12f
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(SolTheme.textSecondary)
                setPadding(0, SolTheme.dp(activity, 2), 0, 0)
            }
        )
        return cell
    }

    private fun themeCellView(
        activity: Activity, cell: ThemeCell, tall: Boolean
    ): LinearLayout {
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = buildString {
                append("Tema ${cell.name}")
                if (cell.inUse) append(", em uso")
                else if (cell.altered) append(", em uso com alterações")
            }
            setOnClickListener { cell.onTap() }
            setOnLongClickListener { cell.onMenu(); true }
        }
        val frame = FrameLayout(activity).apply {
            background = NeoUi.glass(
                activity, 18, SolTheme.surface, SolTheme.accent,
                if (cell.inUse) 2f else 1.2f
            )
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(
                        0, 0, view.width, view.height,
                        SolTheme.dp(activity, 18).toFloat()
                    )
                }
            }
        }
        frame.addView(
            previewView(activity, cell.snapshot, tall),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        if (cell.custom) {
            val menu = TextView(activity).apply {
                text = "⋯"
                textSize = 18f
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(0xFFFFFFFF.toInt())
                background = SolTheme.rounded(
                    activity, 0x99000000.toInt(), 999, 0x33FFFFFF
                )
                isClickable = true
                isFocusable = true
                contentDescription = "Opções do tema ${cell.name}"
                setOnClickListener { cell.onMenu() }
            }
            frame.addView(
                menu,
                FrameLayout.LayoutParams(
                    SolTheme.dp(activity, 40), SolTheme.dp(activity, 40),
                    Gravity.TOP or Gravity.END
                ).apply {
                    topMargin = SolTheme.dp(activity, 8)
                    marginEnd = SolTheme.dp(activity, 8)
                }
            )
        }
        if (cell.inUse || cell.altered) {
            val check = FrameLayout(activity).apply {
                background = SolTheme.rounded(
                    activity, SolTheme.accent, 999, 0xFFFFFFFF.toInt()
                )
                addView(
                    ImageView(activity).apply {
                        setImageResource(R.drawable.ic_check)
                        setColorFilter(0xFFFFFFFF.toInt())
                        setPadding(
                            SolTheme.dp(activity, 5),
                            SolTheme.dp(activity, 5),
                            SolTheme.dp(activity, 5),
                            SolTheme.dp(activity, 5)
                        )
                    },
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
            val gravity = if (cell.custom) {
                Gravity.BOTTOM or Gravity.END
            } else {
                Gravity.TOP or Gravity.END
            }
            frame.addView(
                check,
                FrameLayout.LayoutParams(
                    SolTheme.dp(activity, 28), SolTheme.dp(activity, 28),
                    gravity
                ).apply {
                    topMargin = SolTheme.dp(activity, 8)
                    bottomMargin = SolTheme.dp(activity, 8)
                    marginEnd = SolTheme.dp(activity, 8)
                }
            )
        }
        wrap.addView(
            frame,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, if (tall) 252 else 202)
            )
        )
        wrap.addView(
            TextView(activity).apply {
                text = cell.name
                textSize = 14.5f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(SolTheme.textPrimary)
                typeface = Typeface.create(
                    Typeface.DEFAULT, Typeface.BOLD
                )
                setPadding(
                    SolTheme.dp(activity, 4), SolTheme.dp(activity, 8),
                    SolTheme.dp(activity, 4), 0
                )
            }
        )
        val subtitle = when {
            cell.inUse -> ThemeGalleryLabels.IN_USE
            cell.altered -> "Em uso, com alterações"
            cell.custom -> ThemeGalleryLabels.CUSTOM
            else -> null
        }
        if (subtitle != null) {
            wrap.addView(
                TextView(activity).apply {
                    text = subtitle
                    textSize = 12f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextColor(
                        if (cell.inUse || cell.altered) {
                            SolTheme.accent
                        } else {
                            SolTheme.textSecondary
                        }
                    )
                    setPadding(0, SolTheme.dp(activity, 2), 0, 0)
                }
            )
        }
        return wrap
    }

    // ------------------------------------------------------------ prévia viva

    private data class PreviewColors(
        val accent: Int, val accentSoft: Int, val accentDeep: Int,
        val onAccent: Int, val bg: Int, val surface: Int,
        val surface2: Int, val border: Int, val borderSoft: Int,
        val text: Int, val textSecondary: Int
    )

    private fun colorsFor(snapshot: ThemeSnapshot): PreviewColors {
        val s = snapshot.normalized()
        val effective = AppThemes.effectiveColors(s)
        val palette = SolTheme.paletteById(s.paletteId)
        val accent = effective.downloadAccent
        val light = ColorMath.luminance(effective.downloadBackground) > 0.5f
        return PreviewColors(
            accent = accent,
            accentSoft = if (accent == palette.accent) {
                palette.accentSoft
            } else {
                ColorMath.lighten(accent, 0.28f)
            },
            accentDeep = if (accent == palette.accent) {
                palette.accentDeep
            } else {
                ColorMath.darken(accent, 0.22f)
            },
            onAccent = SolTheme.onColor(accent),
            bg = effective.downloadBackground,
            surface = effective.downloadSurface,
            surface2 = if (light) {
                ColorMath.darken(effective.downloadSurface, 0.07f)
            } else {
                ColorMath.lighten(effective.downloadSurface, 0.10f)
            },
            border = if (light) {
                ColorMath.darken(effective.downloadSurface, 0.18f)
            } else {
                ColorMath.lighten(effective.downloadSurface, 0.22f)
            },
            borderSoft = if (light) {
                ColorMath.darken(effective.downloadSurface, 0.10f)
            } else {
                ColorMath.lighten(effective.downloadSurface, 0.14f)
            },
            text = effective.downloadText,
            textSecondary = if (light) {
                0xFF57534E.toInt()
            } else {
                0xFFB8B2C7.toInt()
            }
        )
    }

    /**
     * Miniatura real do aplicativo naquele tema (2.2.0): busca,
     * avatares de canais com nome, capas coloridas de exemplo,
     * cartões e botões nas cores/layout do tema e os chips de
     * navegação do topo — como nas ilustrações aprovadas,
     * gerada das opções reais.
     */
    private fun previewView(
        activity: Activity, snapshot: ThemeSnapshot, tall: Boolean
    ): View {
        fun dp(v: Int) = SolTheme.dp(activity, v)
        val s = snapshot.normalized()
        val colors = colorsFor(s)
        val dl = s.appearance.effectiveDownload()
        val titles = listOf(
            "Abertura do herói", "Tema da batalha", "Noite sem fim",
            "Coração valente", "Luz da cidade"
        )
        val metas = listOf(
            "UNIONZ GEEK • 3:24", "UNIONZ GEEK • 2:58",
            "UNIONZ GEEK • 4:12", "UNIONZ GEEK • 3:41",
            "UNIONZ GEEK • 3:05"
        )
        val channels = listOf("UNIONZ", "Geek Hits", "Studio", "Vozes")

        fun smallText(
            text: String, size: Float, color: Int, bold: Boolean = false,
            lines: Int = 1
        ) = TextView(activity).apply {
            this.text = text
            textSize = size
            maxLines = lines
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setTextColor(color)
            if (bold) {
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
        }

        fun coverImage(
            variant: Int, radius: Int, badge: String? = null,
            playBadge: Boolean = false
        ): FrameLayout {
            val frame = FrameLayout(activity).apply {
                background = SolTheme.rounded(
                    activity, colors.surface2, radius,
                    SolTheme.withAlpha(colors.accent, 0x59)
                )
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(
                        view: View, outline: Outline
                    ) {
                        outline.setRoundRect(
                            0, 0, view.width, view.height,
                            dp(radius).toFloat()
                        )
                    }
                }
            }
            frame.addView(
                ImageView(activity).apply {
                    setImageBitmap(
                        AppearanceUi.previewCoverBitmap(
                            variant, Appearance.FILL_CROP
                        )
                    )
                    scaleType = ImageView.ScaleType.CENTER_CROP
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            if (badge != null) {
                frame.addView(
                    smallText(badge, 7.5f, colors.onAccent, bold = true)
                        .apply {
                            background = NeoUi.pill(
                                activity, true, colors.accent,
                                colors.surface2
                            )
                            setPadding(dp(5), dp(2), dp(5), dp(2))
                        },
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.START
                    ).apply {
                        topMargin = dp(5)
                        marginStart = dp(5)
                    }
                )
            }
            if (playBadge) {
                val play = FrameLayout(activity).apply {
                    background = NeoUi.circle(
                        activity, true, colors.accent, colors.surface2
                    )
                    addView(
                        ImageView(activity).apply {
                            setImageResource(R.drawable.ic_play)
                            setColorFilter(colors.onAccent)
                            setPadding(dp(6), dp(6), dp(6), dp(6))
                        },
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                }
                frame.addView(
                    play,
                    FrameLayout.LayoutParams(dp(26), dp(26),
                        Gravity.BOTTOM or Gravity.END).apply {
                        bottomMargin = dp(5)
                        marginEnd = dp(5)
                    }
                )
            }
            return frame
        }

        fun actionButton(label: String, primary: Boolean): TextView =
            smallText(
                label, 8.5f,
                if (primary) colors.onAccent else colors.text,
                bold = true
            ).apply {
                gravity = Gravity.CENTER
                background = if (primary) {
                    SolTheme.pillWith(
                        colors.accentSoft, colors.accent, colors.accentDeep
                    )
                } else {
                    SolTheme.rounded(
                        activity, colors.surface2, 999, colors.borderSoft
                    )
                }
                setPadding(dp(4), dp(5), dp(4), dp(5))
            }

        fun actionsRow(): LinearLayout {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            }
            if (dl.roundActions) {
                row.gravity = Gravity.END
                row.addView(
                    actionButton("▶", true),
                    LinearLayout.LayoutParams(dp(30), dp(24))
                )
                return row
            }
            val labels = if (
                dl.compactActions
            ) {
                listOf("MP3", "MP4")
            } else {
                listOf("Ouvir", "MP3", "MP4")
            }
            labels.forEachIndexed { index, label ->
                row.addView(
                    actionButton(label, index == 0),
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { if (index > 0) marginStart = dp(4) }
                )
            }
            return row
        }

        fun cardBg(): android.graphics.drawable.Drawable =
            when (dl.cardStyle) {
                DownloadAppearance.CARD_SEM ->
                    NeoUi.glass(
                        activity, 14, colors.bg, colors.accent, 1f, 0x26
                    )
                DownloadAppearance.CARD_CONTORNO ->
                    NeoUi.glass(
                        activity, 14, colors.bg, colors.accent, 1.1f, 0x40
                    )
                DownloadAppearance.CARD_VIDRO ->
                    NeoUi.glass(
                        activity, 14, colors.surface, colors.accent,
                        1.3f, 0xA6
                    )
                else -> NeoUi.glass(
                    activity, 14, colors.surface, colors.accent,
                    1.2f, 0xE8
                )
            }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            // 2.12.0: tema com foto mostra a foto na prévia,
            // com a opacidade/holofote daquele tema.
            val baseBg = NeoUi.background(
                colors.accent, colors.bg, colors.surface, colors.surface2
            )
            val wpBitmap = if (s.appearance.hasWallpaper) {
                WallpaperStore.bitmap(activity, s.appearance.wallpaperId)
            } else {
                null
            }
            background = if (wpBitmap != null) {
                WallpaperDrawable(
                    baseBg, wpBitmap,
                    s.appearance.wallpaperOpacity,
                    s.appearance.wallpaperSpotlight,
                    colors.bg
                )
            } else {
                baseBg
            }
            setPadding(dp(10), dp(9), dp(10), dp(8))
        }

        // Topo da miniatura: ícone único + nome, como no app
        // (sem sino: o selo mora no próprio ícone).
        val previewHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(1), 0, dp(1), dp(7))
        }
        previewHeader.addView(
            AppIcon.build(
                activity, 22, accent = colors.accent,
                showBadge = false,
                descriptionText = "Ícone do Guren Player"
            ),
            LinearLayout.LayoutParams(dp(22), dp(22))
        )
        previewHeader.addView(
            smallText("Guren Player", 11f, colors.text, bold = true)
                .apply { setPadding(dp(6), 0, 0, 0) },
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        root.addView(previewHeader)

        // Busca.
        val search = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NeoUi.pill(
                activity, false, colors.accent, colors.surface
            )
            setPadding(dp(9), dp(6), dp(9), dp(6))
        }
        search.addView(
            ImageView(activity).apply {
                setImageResource(R.drawable.ic_search)
                setColorFilter(colors.textSecondary)
            },
            LinearLayout.LayoutParams(dp(13), dp(13))
        )
        search.addView(
            smallText(
                "Buscar músicas...", 9.5f, colors.textSecondary
            ).apply { setPadding(dp(5), 0, 0, 0) }
        )
        root.addView(search)

        // Canais em avatares redondos com nome.
        if (dl.channelStyle != DownloadAppearance.CHANNEL_SEM_AVATAR) {
            val channelRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(7), 0, 0)
            }
            val avatarColors = listOf(
                colors.accent, 0xFFFF5E9C.toInt(),
                0xFF2AD4C4.toInt(), 0xFFFFB020.toInt()
            )
            channels.forEachIndexed { index, name ->
                val item = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                val avatar = FrameLayout(activity).apply {
                    background = SolTheme.pillWith(
                        ColorMath.lighten(avatarColors[index], 0.25f),
                        avatarColors[index],
                        ColorMath.darken(avatarColors[index], 0.25f)
                    )
                    addView(
                        smallText(
                            name.take(1), 11f,
                            SolTheme.onColor(avatarColors[index]),
                            bold = true
                        ).apply { gravity = Gravity.CENTER },
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            Gravity.CENTER
                        )
                    )
                }
                val avatarSize = if (tall) 36 else 30
                item.addView(
                    avatar,
                    LinearLayout.LayoutParams(dp(avatarSize), dp(avatarSize))
                )
                if (tall || dl.channelStyle ==
                    DownloadAppearance.CHANNEL_AVATARES
                ) {
                    item.addView(
                        smallText(name, 7.5f, colors.textSecondary).apply {
                            gravity = Gravity.CENTER
                            setPadding(dp(1), dp(2), dp(1), 0)
                        }
                    )
                }
                channelRow.addView(
                    item,
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                )
            }
            root.addView(channelRow)
        }

        // Conteúdo no layout do tema.
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(7), 0, 0)
        }
        when (dl.layout) {
            DownloadAppearance.LAYOUT_GRADE -> {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                for (index in 0 until 2) {
                    val item = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        if (dl.cardStyle != DownloadAppearance.CARD_SEM) {
                            background = cardBg()
                            setPadding(dp(5), dp(5), dp(5), dp(5))
                        }
                    }
                    val coverH = when {
                        dl.thumbShape ==
                            DownloadAppearance.SHAPE_POSTER -> 86
                        tall -> 74
                        else -> 64
                    }
                    item.addView(
                        coverImage(
                            index, 9,
                            badge = if (index == 0) "NOVO" else null,
                            playBadge = false
                        ),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(coverH)
                        )
                    )
                    item.addView(
                        smallText(titles[index], 8.5f, colors.text,
                            bold = true).apply {
                            setPadding(0, dp(4), 0, 0)
                        }
                    )
                    item.addView(
                        smallText(metas[index], 7.5f, colors.textSecondary)
                    )
                    row.addView(
                        item,
                        LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        ).apply {
                            if (index == 1) marginStart = dp(6)
                        }
                    )
                }
                body.addView(row)
                if (tall) body.addView(actionsRow())
            }
            DownloadAppearance.LAYOUT_CARDS -> {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg()
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                }
                val coverH = when {
                    dl.thumbShape == DownloadAppearance.SHAPE_POSTER -> 90
                    dl.showBanner -> 68
                    tall -> 76
                    else -> 64
                }
                card.addView(
                    coverImage(0, 9, badge = "NOVO", playBadge = false),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(coverH)
                    )
                )
                card.addView(
                    smallText(titles[0], 9.5f, colors.text, bold = true)
                        .apply { setPadding(0, dp(5), 0, 0) }
                )
                card.addView(
                    smallText(metas[0], 8f, colors.textSecondary)
                )
                card.addView(actionsRow())
                body.addView(card)
            }
            else -> {
                val rows = if (tall) 2 else 2
                for (index in 0 until rows) {
                    val card = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = cardBg()
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                    }
                    val top = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val thumb = if (
                        dl.thumbShape ==
                        DownloadAppearance.SHAPE_QUADRADA ||
                        dl.thumbShape ==
                        DownloadAppearance.SHAPE_REDONDA
                    ) {
                        50
                    } else {
                        66
                    }
                    top.addView(
                        coverImage(
                            index,
                            if (dl.thumbShape ==
                                DownloadAppearance.SHAPE_REDONDA
                            ) 999 else 8,
                            badge = if (index == 0) "NOVO" else null
                        ),
                        LinearLayout.LayoutParams(dp(thumb), dp(46))
                    )
                    top.addView(
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(7), 0, dp(2), 0)
                            addView(
                                smallText(
                                    titles[index], 9f, colors.text,
                                    bold = true, lines = 2
                                )
                            )
                            addView(
                                smallText(
                                    metas[index], 7.5f,
                                    colors.textSecondary
                                ).apply { setPadding(0, dp(2), 0, 0) }
                            )
                        },
                        LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        )
                    )
                    card.addView(top)
                    if (index == 0 || tall) card.addView(actionsRow())
                    body.addView(
                        card,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { if (index > 0) topMargin = dp(6) }
                    )
                }
            }
        }
        // 2.14.1: hub de quatro itens no topo da prévia, como
        // no app (sem barra inferior).
        val nav = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(7) }
        }
        TopNavLogic.ORDER.forEachIndexed { index, dest ->
            val chip = smallText(
                dest.label, 7.5f,
                if (index == 0) colors.onAccent
                else colors.textSecondary,
                bold = index == 0
            ).apply {
                gravity = Gravity.CENTER
                background = NeoUi.pill(
                    activity, index == 0, colors.accent,
                    colors.surface2
                )
                setPadding(dp(7), dp(4), dp(7), dp(4))
                maxLines = 1
            }
            nav.addView(
                chip,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (index > 0) marginStart = dp(4) }
            )
        }
        root.addView(nav)
        root.addView(body)
        root.addView(
            View(activity),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        return root
    }
}
