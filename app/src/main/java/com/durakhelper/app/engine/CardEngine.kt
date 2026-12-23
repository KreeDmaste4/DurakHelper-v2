package com.durakhelper.app.engine

/** Suits in the standard four-suit deck used by Durak. */
enum class Suit(val symbol: String, val isRed: Boolean, val title: String) {
    SPADES("♠", false, "Пики"),
    CLUBS("♣", false, "Трефы"),
    DIAMONDS("♦", true, "Бубны"),
    HEARTS("♥", true, "Червы");

    companion object {
        fun fromName(value: String): Suit? = entries.firstOrNull {
            it.name.equals(value, ignoreCase = true) || it.title.equals(value, ignoreCase = true)
        }
    }
}

enum class CardZone {
    HAND, TABLE, DISCARDED,
    OPPONENT_1, OPPONENT_2, OPPONENT_3, OPPONENT_4, OPPONENT_5;

    companion object {
        fun opponent(index: Int): CardZone = when (index) {
            1 -> OPPONENT_1
            2 -> OPPONENT_2
            3 -> OPPONENT_3
            4 -> OPPONENT_4
            5 -> OPPONENT_5
            else -> throw IllegalArgumentException("Номер соперника должен быть от 1 до 5")
        }
    }
}

data class PlayingCard(val rank: String, val suit: Suit) {
    val key: String get() = "$rank|${suit.name}"
    val shortName: String get() = "$rank${suit.symbol}"
    override fun toString(): String = shortName
}

object CardCatalog {
    val rankOrder = listOf("2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K", "A")

    /** Standard 24..52-card decks, in four-card increments. */
    val supportedDeckSizes = (24..52 step 4).toList()

    fun cards(deckSize: Int): List<PlayingCard> {
        require(deckSize in supportedDeckSizes) { "Поддерживаются колоды 24, 28, ..., 52 карты" }
        val ranks = rankOrder.takeLast(deckSize / Suit.entries.size)
        return ranks.flatMap { rank -> Suit.entries.map { suit -> PlayingCard(rank, suit) } }
    }

    fun fromKey(key: String): PlayingCard? {
        val parts = key.split('|')
        if (parts.size != 2) return null
        val suit = runCatching { Suit.valueOf(parts[1]) }.getOrNull() ?: return null
        if (parts[0] !in rankOrder) return null
        return PlayingCard(parts[0], suit)
    }

    fun rankValue(rank: String): Int = rankOrder.indexOf(rank)
}

data class OpponentEstimate(
    val opponentNumber: Int,
    val handCount: Int,
    val possibleCards: Int,
    val knownCards: List<PlayingCard>,
    val knownBeatingCards: List<PlayingCard>,
    val beatingCardCount: Int?,
    val chanceToBeat: Double?
)

data class AnalysisResult(
    val deckSize: Int,
    val knownCount: Int,
    val unknownCount: Int,
    val opponentCardsTotal: Int,
    val estimatedDrawPile: Int,
    val consistencyMessage: String?,
    val opponents: List<OpponentEstimate>,
    val unknownCards: List<PlayingCard>
)

class CardLedger(deckSize: Int = 36) {
    var deckSize: Int = deckSize
        private set

    private val zones = linkedMapOf<String, CardZone>()

    fun setDeckSize(newSize: Int) {
        require(newSize in CardCatalog.supportedDeckSizes)
        val allowed = CardCatalog.cards(newSize).mapTo(HashSet()) { it.key }
        zones.keys.toList().filterNot { it in allowed }.forEach(zones::remove)
        deckSize = newSize
    }

    /** A card can exist in only one known zone. Moving it replaces its previous zone. */
    fun put(card: PlayingCard, zone: CardZone) {
        require(card in CardCatalog.cards(deckSize)) { "Карты $card нет в выбранной колоде" }
        zones[card.key] = zone
    }

    fun replaceZone(zone: CardZone, cards: Collection<PlayingCard>) {
        zones.entries.removeAll { it.value == zone }
        cards.forEach { put(it, zone) }
    }

    fun remove(card: PlayingCard) { zones.remove(card.key) }

    fun clear() { zones.clear() }

    fun cardsIn(zone: CardZone): List<PlayingCard> = zones
        .filterValues { it == zone }
        .keys.mapNotNull(CardCatalog::fromKey)
        .sortedWith(compareBy<PlayingCard> { CardCatalog.rankValue(it.rank) }.thenBy { it.suit.ordinal })

    fun allKnown(): Set<PlayingCard> = zones.keys.mapNotNullTo(LinkedHashSet(), CardCatalog::fromKey)

    fun moveAll(from: CardZone, to: CardZone): List<PlayingCard> {
        val moving = cardsIn(from)
        moving.forEach { put(it, to) }
        return moving
    }

    fun load(
        deckSize: Int,
        hand: Collection<PlayingCard>,
        table: Collection<PlayingCard>,
        discarded: Collection<PlayingCard>,
        opponentHands: Map<Int, Collection<PlayingCard>> = emptyMap()
    ) {
        setDeckSize(deckSize)
        zones.clear()
        hand.forEach { put(it, CardZone.HAND) }
        table.forEach { put(it, CardZone.TABLE) }
        discarded.forEach { put(it, CardZone.DISCARDED) }
        opponentHands.forEach { (index, cards) -> cards.forEach { put(it, CardZone.opponent(index)) } }
    }

    fun opponentCards(index: Int): List<PlayingCard> = cardsIn(CardZone.opponent(index))

    fun analyze(
        opponentHandCounts: List<Int>,
        trump: Suit,
        attackCard: PlayingCard?
    ): AnalysisResult {
        require(opponentHandCounts.all { it >= 0 })
        val fullDeck = CardCatalog.cards(deckSize)
        val unknown = fullDeck.filterNot { zones.containsKey(it.key) }
        val opponentsTotal = opponentHandCounts.sum()
        val unknownOpponentCardsTotal = opponentHandCounts.mapIndexed { index, count ->
            (count - opponentCards(index + 1).size).coerceAtLeast(0)
        }.sum()
        val drawPile = unknown.size - unknownOpponentCardsTotal
        val hasAttack = attackCard != null && zones[attackCard.key] == CardZone.TABLE
        val beatingCards = if (hasAttack) unknown.filter { beats(it, attackCard!!, trump) } else emptyList()

        val estimates = opponentHandCounts.mapIndexed { index, handCount ->
            val knownInHand = opponentCards(index + 1)
            val knownBeating = if (hasAttack) knownInHand.filter { beats(it, attackCard!!, trump) } else emptyList()
            val unknownSlots = (handCount - knownInHand.size).coerceAtLeast(0)
            val unknownChance = if (hasAttack && knownBeating.isEmpty()) {
                probabilityOfAtLeastOne(unknown.size, beatingCards.size, unknownSlots)
            } else null
            val chance = if (!hasAttack) null else if (knownBeating.isNotEmpty()) 1.0 else unknownChance
            OpponentEstimate(
                opponentNumber = index + 1,
                handCount = handCount,
                possibleCards = unknown.size,
                knownCards = knownInHand,
                knownBeatingCards = knownBeating,
                beatingCardCount = if (hasAttack) beatingCards.size else null,
                chanceToBeat = chance
            )
        }
        val message = when {
            zones.size > fullDeck.size -> "Ошибка учёта: известных карт больше, чем в колоде."
            drawPile < 0 -> "Проверка: у соперников указано больше карт, чем осталось неизвестных."
            estimates.any { it.knownCards.size > it.handCount } -> "Проверка: в известной руке соперника отмечено больше карт, чем указано в его счётчике."
            attackCard != null && !hasAttack -> "Выбранная карта атаки не отмечена как карта на столе."
            else -> null
        }
        return AnalysisResult(
            deckSize = deckSize,
            knownCount = zones.size,
            unknownCount = unknown.size,
            opponentCardsTotal = opponentsTotal,
            estimatedDrawPile = drawPile.coerceAtLeast(0),
            consistencyMessage = message,
            opponents = estimates,
            unknownCards = unknown
        )
    }

    private fun beats(candidate: PlayingCard, attack: PlayingCard, trump: Suit): Boolean {
        if (candidate.suit == attack.suit) {
            return CardCatalog.rankValue(candidate.rank) > CardCatalog.rankValue(attack.rank)
        }
        return candidate.suit == trump && attack.suit != trump
    }

    /** Hypergeometric probability: a k-card hand contains at least one of m winning cards. */
    private fun probabilityOfAtLeastOne(totalUnknown: Int, winningCards: Int, handCount: Int): Double {
        if (handCount <= 0 || winningCards <= 0 || totalUnknown <= 0) return 0.0
        if (handCount >= totalUnknown) return 1.0
        val nonWinning = totalUnknown - winningCards
        if (handCount > nonWinning) return 1.0
        var probabilityOfNone = 1.0
        repeat(handCount) { i ->
            probabilityOfNone *= (nonWinning - i).toDouble() / (totalUnknown - i).toDouble()
        }
        return (1.0 - probabilityOfNone).coerceIn(0.0, 1.0)
    }
}
