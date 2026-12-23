package com.durakhelper.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.durakhelper.app.capture.ScreenCaptureService
import com.durakhelper.app.engine.CardCatalog
import com.durakhelper.app.engine.CardLedger
import com.durakhelper.app.engine.CardZone
import com.durakhelper.app.engine.MoveAdvisor
import com.durakhelper.app.engine.PlayingCard
import com.durakhelper.app.engine.Suit
import java.util.Locale

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("durak_helper", Context.MODE_PRIVATE) }
    private val capturePrefs by lazy { getSharedPreferences("screen_capture", Context.MODE_PRIVATE) }
    private lateinit var ledger: CardLedger
    private lateinit var deckSpinner: Spinner
    private lateinit var playersSpinner: Spinner
    private lateinit var trumpSpinner: Spinner
    private lateinit var opponentCountsInput: EditText
    private lateinit var handSummary: TextView
    private lateinit var tableSummary: TextView
    private lateinit var discardSummary: TextView
    private lateinit var attackSpinner: Spinner
    private lateinit var trackedOpponentSpinner: Spinner
    private lateinit var opponentSummary: TextView
    private lateinit var resultText: TextView
    private lateinit var captureText: TextView
    private lateinit var startCaptureButton: Button
    private val handler = Handler(Looper.getMainLooper())
    private var lastOcrPreview = ""

    private val refreshRunnable = object : Runnable {
        override fun run() {
            val preview = capturePrefs.getString("last_preview", "") ?: ""
            val timestamp = capturePrefs.getLong("last_frame_time", 0L)
            if (preview != lastOcrPreview) {
                lastOcrPreview = preview
                captureText.text = if (preview.isBlank()) {
                    "Автораспознавание: ожидаю кадр игры."
                } else {
                    "Распознаны возможные достоинства в нижней зоне: $preview\nМасть пока не подтверждена — проверь карты вручную."
                }
            }
            if (timestamp > 0L) {
                val ageSeconds = ((System.currentTimeMillis() - timestamp) / 1000L).coerceAtLeast(0)
                if (ageSeconds > 8) captureText.text = "Захват экрана запущен, ожидаю новый кадр…"
            }
            handler.postDelayed(this, 1200L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialDeck = prefs.getInt("deck_size", 36).takeIf { it in CardCatalog.supportedDeckSizes } ?: 36
        ledger = CardLedger(initialDeck)
        ledger.load(
            initialDeck,
            loadCards("hand"),
            loadCards("table"),
            loadCards("discarded"),
            (1..5).associateWith { loadCards("opponent_$it") }
        )
        buildScreen(initialDeck)
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(refreshRunnable)
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun buildScreen(initialDeck: Int) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF111318.toInt())
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(28))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        content.addView(text("DURAK HELPER", 25, 0xFFFFFFFF.toInt(), true))
        content.addView(text("Учёт карт и статистика партии", 14, 0xFFB9BBC5.toInt(), false).apply {
            setPadding(0, dp(4), 0, dp(10))
        })
        content.addView(makeButton("Новая партия / очистить учёт") { confirmResetGame() }, matchWidth().apply { bottomMargin = dp(6) })

        deckSpinner = addSpinner(content, "Размер колоды", CardCatalog.supportedDeckSizes.map(Int::toString), initialDeck.toString())
        playersSpinner = addSpinner(content, "Игроков всего (включая тебя)", (2..6).map(Int::toString), prefs.getInt("players", 3).coerceIn(2, 6).toString())
        opponentCountsInput = EditText(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF8D909B.toInt())
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setText(prefs.getString("opponent_counts", "6,6"))
            hint = "Например: 6,6"
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setBackgroundColor(0xFF252833.toInt())
        }
        addLabel(content, "Карт у соперников по порядку, через запятую")
        content.addView(opponentCountsInput, matchWidth())

        trumpSpinner = addSpinner(content, "Козырная масть", Suit.entries.map { "${it.symbol} ${it.title}" }, prefs.getString("trump", Suit.SPADES.name) ?: Suit.SPADES.name)
        trumpSpinner.setSelection(Suit.entries.indexOf(Suit.valueOf(prefs.getString("trump", Suit.SPADES.name) ?: Suit.SPADES.name)).coerceAtLeast(0))

        addSectionTitle(content, "Известные карты")
        handSummary = addZoneRow(content, "Мои карты", CardZone.HAND)
        tableSummary = addZoneRow(content, "Карты на столе", CardZone.TABLE)
        discardSummary = addZoneRow(content, "Бито / вышли из игры", CardZone.DISCARDED)

        addSectionTitle(content, "Известные карты соперников")
        trackedOpponentSpinner = addSpinner(content, "Выбери соперника", (1..5).map { "Игрок $it" }, "Игрок 1")
        val opponentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        opponentSummary = text("Известные карты игрока 1: —", 13, 0xFFE0E1E6.toInt(), false)
        opponentRow.addView(opponentSummary, LinearLayout.LayoutParams(0, -2, 1f))
        opponentRow.addView(makeButton("Изменить") {
            showCardPicker("Известные карты игрока ${trackedOpponentSpinner.selectedItemPosition + 1}", CardZone.opponent(trackedOpponentSpinner.selectedItemPosition + 1))
        })
        content.addView(opponentRow, matchWidth().apply { topMargin = dp(5) })
        content.addView(makeButton("Игрок забрал карты со стола") { recordOpponentTookTableCards() }, matchWidth().apply { topMargin = dp(8) })
        content.addView(makeButton("Игрок сыграл известную карту") { playKnownOpponentCard() }, matchWidth().apply { topMargin = dp(6) })
        content.addView(makeButton("Карты на столе ушли в бито") { moveTableToDiscard() }, matchWidth().apply { topMargin = dp(6) })

        addLabel(content, "Какая карта лежит первой в атаке")
        attackSpinner = Spinner(this)
        content.addView(attackSpinner, matchWidth())
        updateAttackSpinner()

        val analyzeButton = makeButton("Рассчитать вероятности") { runAnalysis() }
        content.addView(analyzeButton, matchWidth().apply { topMargin = dp(12) })
        resultText = text("Добавь известные карты и нажми «Рассчитать вероятности».", 14, 0xFFE0E1E6.toInt(), false).apply {
            setPadding(dp(12), dp(14), dp(12), dp(14))
            setBackgroundColor(0xFF20232D.toInt())
        }
        content.addView(resultText, matchWidth().apply { topMargin = dp(8) })

        addSectionTitle(content, "Распознавание экрана")
        captureText = text("Захват экрана выключен. Для начала Android запросит разрешение на трансляцию экрана.", 13, 0xFFB9BBC5.toInt(), false).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(0xFF20232D.toInt())
        }
        content.addView(captureText, matchWidth())
        startCaptureButton = makeButton("Начать захват экрана") { beginCaptureFlow() }
        content.addView(startCaptureButton, matchWidth().apply { topMargin = dp(10) })
        content.addView(makeButton("Остановить захват") {
            stopService(Intent(this, ScreenCaptureService::class.java))
            captureText.text = "Захват экрана остановлен."
        }, matchWidth().apply { topMargin = dp(7) })
        content.addView(text(
            "Важно: распознавание сейчас выдаёт кандидатов по достоинству карты в нижней зоне экрана. Масть, карта на столе и игровые действия требуют подтверждения. Не используй OCR-подсказку как уже подтверждённую карту.",
            12, 0xFF9296A3.toInt(), false
        ).apply { setPadding(0, dp(12), 0, 0) })

        deckSpinner.onItemSelectedListener = simpleSelectionListener {
            val newSize = deckSpinner.selectedItem.toString().toInt()
            if (newSize != ledger.deckSize) {
                ledger.setDeckSize(newSize)
                saveLedger()
                refreshZoneSummaries()
                updateAttackSpinner()
                resultText.text = "Колода изменена на $newSize карт. Карты, которых нет в новой колоде, удалены из учёта."
            }
            prefs.edit().putInt("deck_size", newSize).apply()
        }
        playersSpinner.onItemSelectedListener = simpleSelectionListener {
            val count = playersSpinner.selectedItem.toString().toInt()
            prefs.edit().putInt("players", count).apply()
            val parsed = parseOpponentCounts()
            if (parsed.size != count - 1) {
                opponentCountsInput.setText(List(count - 1) { "6" }.joinToString(","))
            }
            (count..5).forEach { inactive -> ledger.replaceZone(CardZone.opponent(inactive), emptyList()) }
            if (::trackedOpponentSpinner.isInitialized) updateTrackedOpponentChoices(count)
            saveLedger()
            refreshZoneSummaries()
        }
        trumpSpinner.onItemSelectedListener = simpleSelectionListener {
            val suit = Suit.entries[trumpSpinner.selectedItemPosition]
            prefs.edit().putString("trump", suit.name).apply()
        }
        trackedOpponentSpinner.onItemSelectedListener = simpleSelectionListener { refreshOpponentSummary() }
        refreshZoneSummaries()
    }

    private fun addZoneRow(parent: LinearLayout, title: String, zone: CardZone): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val summary = text("$title: —", 14, 0xFFE0E1E6.toInt(), false)
        row.addView(summary, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(makeButton("Изменить") { showCardPicker(title, zone) })
        parent.addView(row, matchWidth().apply { topMargin = dp(5) })
        return summary
    }

    private fun showCardPicker(title: String, zone: CardZone) {
        val selected = ledger.cardsIn(zone).toMutableSet()
        val dialogContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        dialogContent.addView(text("Отметь карты, которые точно известны.", 13, 0xFF555555.toInt(), false))
        val grid = GridLayout(this).apply { columnCount = 4 }
        val all = CardCatalog.cards(ledger.deckSize)
        all.forEach { card ->
            val usedElsewhere = ledger.allKnown().contains(card) && card !in selected
            val button = Button(this).apply {
                isAllCaps = false
                text = card.shortName
                textSize = 15f
                isEnabled = !usedElsewhere
                setTextColor(if (card.suit.isRed) 0xFFB71C1C.toInt() else 0xFF202020.toInt())
                setBackgroundColor(if (card in selected) 0xFFC9BDF5.toInt() else 0xFFECECF1.toInt())
                setOnClickListener {
                    if (!selected.add(card)) selected.remove(card)
                    setBackgroundColor(if (card in selected) 0xFFC9BDF5.toInt() else 0xFFECECF1.toInt())
                }
            }
            val lp = GridLayout.LayoutParams().apply {
                width = 0
                height = dp(52)
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            grid.addView(button, lp)
        }
        val cardScroll = ScrollView(this).apply { addView(grid) }
        dialogContent.addView(cardScroll, LinearLayout.LayoutParams(-1, dp(360)))
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(dialogContent)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ ->
                ledger.replaceZone(zone, selected)
                saveLedger()
                refreshZoneSummaries()
                updateAttackSpinner()
                resultText.text = "Список «$title» обновлён."
            }
            .show()
    }

    private fun runAnalysis() {
        val counts = parseOpponentCounts()
        val expected = playersSpinner.selectedItem.toString().toInt() - 1
        if (counts.size != expected) {
            Toast.makeText(this, "Укажи $expected значений количества карт через запятую.", Toast.LENGTH_LONG).show()
            return
        }
        if (counts.any { it < 0 }) {
            Toast.makeText(this, "Количество карт не может быть отрицательным.", Toast.LENGTH_SHORT).show()
            return
        }
        prefs.edit().putString("opponent_counts", opponentCountsInput.text.toString()).apply()
        val trump = Suit.entries[trumpSpinner.selectedItemPosition]
        val tableCards = ledger.cardsIn(CardZone.TABLE)
        val attackCard = tableCards.getOrNull(attackSpinner.selectedItemPosition)
        val result = ledger.analyze(counts, trump, attackCard)
        val output = StringBuilder()
        output.append("Колода: ${result.deckSize}\n")
        output.append("Известно карт: ${result.knownCount}\n")
        output.append("Неизвестно: ${result.unknownCount}\n")
        output.append("Суммарно у соперников: ${result.opponentCardsTotal}\n")
        output.append("Остаток колоды (расчёт): ${result.estimatedDrawPile}\n")
        if (attackCard != null) {
            output.append("\nАтака: ${attackCard.shortName}; козырь: ${trump.symbol}\n")
            output.append("Неизвестных карт, способных покрыть атаку: ${result.opponents.firstOrNull()?.beatingCardCount ?: 0}\n")
        } else {
            output.append("\nЧтобы оценить шанс отбоя, отметь карту атаки на столе.\n")
        }
        result.opponents.forEach { opponent ->
            output.append("\nИгрок ${opponent.opponentNumber}: ${opponent.handCount} карт")
            if (opponent.knownCards.isNotEmpty()) {
                output.append("\n  Известные карты: ${opponent.knownCards.joinToString(" ")}")
            }
            if (opponent.knownBeatingCards.isNotEmpty()) {
                output.append("\n  Уже известная карта для отбоя: ${opponent.knownBeatingCards.joinToString(" ")}")
            }
            opponent.chanceToBeat?.let {
                output.append("\n  Шанс иметь карту для отбоя: ${String.format(Locale.US, "%.1f", it * 100)}%")
            }
        }

        val myHand = ledger.cardsIn(CardZone.HAND)
        if (counts.size == 1 && myHand.isNotEmpty()) {
            if (attackCard == null) {
                val suggestions = MoveAdvisor.recommendAttacks(
                    hand = myHand,
                    deckSize = ledger.deckSize,
                    knownCards = ledger.allKnown(),
                    knownOpponentCards = ledger.opponentCards(1),
                    opponentHandCount = counts.first(),
                    trump = trump
                )
                output.append("\n\nРЕКОМЕНДАЦИЯ ДЛЯ АТАКИ")
                suggestions.take(3).forEachIndexed { index, move ->
                    output.append("\n${index + 1}. ${move.card.shortName} — шанс отбоя ${String.format(Locale.US, "%.1f", move.chanceOpponentCanBeat * 100)}%")
                    output.append("; цена карты: ${move.resourceCost}")
                }
                if (suggestions.isEmpty()) output.append("\nНет доступных карт для атаки.")
                output.append("\nОценка вероятностная: неизвестные карты распределяются случайно.")
            } else {
                val defenses = MoveAdvisor.recommendDefenses(myHand, attackCard, trump)
                output.append("\n\nРЕКОМЕНДАЦИЯ ДЛЯ ЗАЩИТЫ")
                if (defenses.isEmpty()) {
                    output.append("\nВ отмеченной руке нет карты, которая бьёт ${attackCard.shortName}.")
                } else {
                    output.append("\nЛучший экономный вариант: ${defenses.first().shortName}")
                    output.append("\nДругие варианты: ${defenses.drop(1).joinToString(" ") { it.shortName }.ifBlank { "нет" }}")
                    output.append("\nСначала предлагаются некозырные карты, затем самые младшие козыри.")
                }
            }
        } else if (myHand.isEmpty()) {
            output.append("\n\nЧтобы получить рекомендацию хода, сначала отметь свои карты в разделе «Мои карты».")
        } else {
            output.append("\n\nПодбор хода пока рассчитан для партии 1 на 1. Для нескольких соперников отображается статистика вероятностей.")
        }
        result.consistencyMessage?.let { output.append("\n\nПроверка данных: $it") }
        output.append("\n\nОценка предполагает случайное распределение неизвестных карт. Событие «забрал» переносит открытые карты со стола в известную руку выбранного соперника. Сам факт взятия не доказывает, что игрок не мог отбиться.")
        resultText.text = output.toString()
    }

    private fun parseOpponentCounts(): List<Int> = opponentCountsInput.text.toString()
        .split(',', ';', ' ', '\n')
        .filter { it.isNotBlank() }
        .map { it.trim().toIntOrNull() ?: -1 }

    private fun beginCaptureFlow() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle("Плавающая панель")
                .setMessage("Разреши отображение поверх других приложений, чтобы видеть статус распознавания во время игры. Это разрешение можно не выдавать — сам захват экрана всё равно будет работать.")
                .setNegativeButton("Без панели") { _, _ -> requestProjectionPermission() }
                .setPositiveButton("Открыть настройки") { _, _ ->
                    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    startActivityForResult(intent, REQUEST_OVERLAY)
                }
                .show()
        } else requestProjectionPermission()
    }

    private fun requestProjectionPermission() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE)
    }

    @Deprecated("The activity result is used for MediaProjection permission on this starter project.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_OVERLAY -> requestProjectionPermission()
            REQUEST_CAPTURE -> {
                if (resultCode == RESULT_OK && data != null) {
                    val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                        putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                        putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
                    }
                    ContextCompat.startForegroundService(this, serviceIntent)
                    captureText.text = "Разрешение получено. Запускаю захват экрана…"
                } else {
                    captureText.text = "Разрешение на захват экрана не выдано."
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) {
            if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) beginCaptureFlow()
            else Toast.makeText(this, "Разреши уведомления, чтобы Android мог показывать статус активного захвата.", Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmResetGame() {
        AlertDialog.Builder(this)
            .setTitle("Начать новую партию?")
            .setMessage("Все отмеченные карты у тебя, на столе, в бито и у соперников будут очищены. Размер колоды и козырь останутся прежними.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Очистить") { _, _ ->
                ledger.clear()
                val activeOpponents = playersSpinner.selectedItem.toString().toInt() - 1
                opponentCountsInput.setText(List(activeOpponents) { "6" }.joinToString(","))
                saveLedger()
                refreshZoneSummaries()
                updateAttackSpinner()
                resultText.text = "Учёт очищен. Можно начинать новую партию."
            }
            .show()
    }

    private fun recordOpponentTookTableCards() {
        val tableCards = ledger.cardsIn(CardZone.TABLE)
        if (tableCards.isEmpty()) {
            Toast.makeText(this, "Сначала отметь карты на столе.", Toast.LENGTH_SHORT).show()
            return
        }
        val opponentNumber = trackedOpponentSpinner.selectedItemPosition + 1
        val counts = parseOpponentCounts().toMutableList()
        val expected = playersSpinner.selectedItem.toString().toInt() - 1
        if (counts.any { it < 0 }) {
            Toast.makeText(this, "Проверь количество карт у соперников.", Toast.LENGTH_SHORT).show()
            return
        }
        while (counts.size < expected) counts += 6
        if (opponentNumber > expected) {
            Toast.makeText(this, "Этот соперник не участвует в текущем количестве игроков.", Toast.LENGTH_SHORT).show()
            return
        }
        ledger.moveAll(CardZone.TABLE, CardZone.opponent(opponentNumber))
        counts[opponentNumber - 1] += tableCards.size
        opponentCountsInput.setText(counts.take(expected).joinToString(","))
        saveLedger()
        refreshZoneSummaries()
        updateAttackSpinner()
        resultText.text = "${tableCards.joinToString(" ")} добавлены в известную руку игрока $opponentNumber. Счётчик его карт увеличен на ${tableCards.size}."
    }

    private fun playKnownOpponentCard() {
        val opponentNumber = trackedOpponentSpinner.selectedItemPosition + 1
        val knownCards = ledger.opponentCards(opponentNumber)
        if (knownCards.isEmpty()) {
            Toast.makeText(this, "У этого соперника пока нет отмеченных известных карт.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Какую карту сыграл игрок $opponentNumber?")
            .setItems(knownCards.map { it.shortName }.toTypedArray()) { _, which ->
                val counts = parseOpponentCounts().toMutableList()
                val expected = playersSpinner.selectedItem.toString().toInt() - 1
                if (counts.any { it < 0 } || opponentNumber > expected) {
                    Toast.makeText(this, "Проверь количество карт и выбранного соперника.", Toast.LENGTH_SHORT).show()
                    return@setItems
                }
                while (counts.size < expected) counts += 6
                val card = knownCards[which]
                ledger.put(card, CardZone.TABLE)
                if (counts[opponentNumber - 1] > 0) counts[opponentNumber - 1]--
                opponentCountsInput.setText(counts.take(expected).joinToString(","))
                saveLedger()
                refreshZoneSummaries()
                updateAttackSpinner()
                resultText.text = "${card.shortName} перенесена из известной руки игрока $opponentNumber на стол."
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun moveTableToDiscard() {
        val moved = ledger.moveAll(CardZone.TABLE, CardZone.DISCARDED)
        if (moved.isEmpty()) {
            Toast.makeText(this, "На столе пока нет отмеченных карт.", Toast.LENGTH_SHORT).show()
            return
        }
        saveLedger()
        refreshZoneSummaries()
        updateAttackSpinner()
        resultText.text = "В бито перенесено: ${moved.joinToString(" ")}."
    }

    private fun updateTrackedOpponentChoices(totalPlayers: Int) {
        if (!::trackedOpponentSpinner.isInitialized) return
        val selected = (trackedOpponentSpinner.selectedItemPosition + 1).coerceIn(1, totalPlayers - 1)
        val values = (1 until totalPlayers).map { "Игрок $it" }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, values)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        trackedOpponentSpinner.adapter = adapter
        trackedOpponentSpinner.setSelection(selected - 1)
    }

    private fun updateAttackSpinner() {
        if (!::attackSpinner.isInitialized) return
        val cards = ledger.cardsIn(CardZone.TABLE)
        val values = if (cards.isEmpty()) listOf("Нет карт на столе") else cards.map { it.shortName }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, values)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        attackSpinner.adapter = adapter
    }

    private fun refreshZoneSummaries() {
        if (!::handSummary.isInitialized) return
        handSummary.text = "Мои карты (${ledger.cardsIn(CardZone.HAND).size}): ${ledger.cardsIn(CardZone.HAND).joinToString(" ").ifBlank { "—" }}"
        tableSummary.text = "На столе (${ledger.cardsIn(CardZone.TABLE).size}): ${ledger.cardsIn(CardZone.TABLE).joinToString(" ").ifBlank { "—" }}"
        discardSummary.text = "Бито (${ledger.cardsIn(CardZone.DISCARDED).size}): ${ledger.cardsIn(CardZone.DISCARDED).joinToString(" ").ifBlank { "—" }}"
        refreshOpponentSummary()
    }

    private fun refreshOpponentSummary() {
        if (!::opponentSummary.isInitialized || !::trackedOpponentSpinner.isInitialized) return
        val number = trackedOpponentSpinner.selectedItemPosition + 1
        val cards = ledger.opponentCards(number)
        opponentSummary.text = "Известные карты игрока $number: ${cards.joinToString(" ").ifBlank { "—" }}"
    }

    private fun saveLedger() {
        prefs.edit()
            .putInt("deck_size", ledger.deckSize)
            .putString("hand", ledger.cardsIn(CardZone.HAND).joinToString(",") { it.key })
            .putString("table", ledger.cardsIn(CardZone.TABLE).joinToString(",") { it.key })
            .putString("discarded", ledger.cardsIn(CardZone.DISCARDED).joinToString(",") { it.key })
            .putString("opponent_counts", if (::opponentCountsInput.isInitialized) opponentCountsInput.text.toString() else "")
            .also { editor ->
                (1..5).forEach { index ->
                    editor.putString("opponent_$index", ledger.opponentCards(index).joinToString(",") { it.key })
                }
            }
            .apply()
    }

    private fun loadCards(key: String): List<PlayingCard> = prefs.getString(key, "").orEmpty()
        .split(',').filter { it.isNotBlank() }.mapNotNull(CardCatalog::fromKey)

    private fun addSpinner(parent: LinearLayout, label: String, values: List<String>, initial: String): Spinner {
        addLabel(parent, label)
        val spinner = Spinner(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, values).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.adapter = adapter
        spinner.setSelection(values.indexOf(initial).coerceAtLeast(0))
        parent.addView(spinner, matchWidth())
        return spinner
    }

    private fun addLabel(parent: LinearLayout, value: String) {
        parent.addView(text(value, 13, 0xFFB9BBC5.toInt(), true).apply {
            setPadding(0, dp(13), 0, dp(5))
        })
    }

    private fun addSectionTitle(parent: LinearLayout, value: String) {
        parent.addView(text(value, 18, 0xFFFFFFFF.toInt(), true).apply {
            setPadding(0, dp(22), 0, dp(6))
        })
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean): TextView = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun makeButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(0xFFFFFFFF.toInt())
        setBackgroundColor(0xFF6550B5.toInt())
        setOnClickListener { action() }
    }

    private fun matchWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun simpleSelectionListener(onSelected: () -> Unit) = object : android.widget.AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = onSelected()
        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
    }

    companion object {
        private const val REQUEST_CAPTURE = 1101
        private const val REQUEST_OVERLAY = 1102
        private const val REQUEST_NOTIFICATIONS = 1103
    }
}
