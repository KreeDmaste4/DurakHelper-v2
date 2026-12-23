package com.durakhelper.app.engine

/** A candidate attack with an estimated chance that the defender can beat it. */
data class AttackMoveRecommendation(
    val card: PlayingCard,
    val chanceOpponentCanBeat: Double,
    val resourceCost: Int
)

/**
 * First strategy layer for classic one-on-one Durak.
 *
 * Unknown cards are treated as a uniformly shuffled pool. This is an estimate,
 * not knowledge of the opponent's actual hand.
 */
object MoveAdvisor {
    fun recommendAttacks(
        hand: Collection<PlayingCard>,
        deckSize: Int,
        knownCards: Set<PlayingCard>,
        knownOpponentCards: Collection<PlayingCard>,
        opponentHandCount: Int,
        trump: Suit
    ): List<AttackMoveRecommendation> {
        require(opponentHandCount >= 0) { "Количество карт соперника не может быть отрицательным" }
        val fullDeck = CardCatalog.cards(deckSize)
        require(hand.all { it in fullDeck }) { "В руке есть карта не из выбранной колоды" }
        require(knownCards.containsAll(hand)) { "Все карты своей руки должны быть отмечены как известные" }
        require(knownCards.containsAll(knownOpponentCards)) { "Известные карты соперника должны быть в общем учёте" }

        val unknown = fullDeck.filterNot { it in knownCards }
        val knownBeatersByRank = knownOpponentCards
        val unknownSlots = (opponentHandCount - knownBeatersByRank.size).coerceAtLeast(0)

        return hand.map { attack ->
            val knownBeating = knownBeatersByRank.any { beats(it, attack, trump) }
            val unknownBeatingCount = unknown.count { beats(it, attack, trump) }
            val chance = when {
                knownBeating -> 1.0
                unknownSlots == 0 || unknownBeatingCount == 0 -> 0.0
                unknownSlots >= unknown.size -> 1.0
                else -> probabilityOfAtLeastOne(
                    totalUnknown = unknown.size,
                    winningCards = unknownBeatingCount,
                    handCount = unknownSlots
                )
            }
            AttackMoveRecommendation(
                card = attack,
                chanceOpponentCanBeat = chance,
                resourceCost = CardCatalog.rankValue(attack.rank) +
                    if (attack.suit == trump) CardCatalog.rankOrder.size else 0
            )
        }.sortedWith(
            compareBy<AttackMoveRecommendation> { it.chanceOpponentCanBeat }
                .thenBy { it.resourceCost }
                .thenBy { it.card.suit.ordinal }
        )
    }

    /** Returns legal single-card defenses, cheapest non-trump / lowest rank first. */
    fun recommendDefenses(
        hand: Collection<PlayingCard>,
        attack: PlayingCard,
        trump: Suit
    ): List<PlayingCard> = hand
        .filter { beats(it, attack, trump) }
        .sortedWith(
            compareBy<PlayingCard> { if (it.suit == trump) 1 else 0 }
                .thenBy { CardCatalog.rankValue(it.rank) }
                .thenBy { it.suit.ordinal }
        )

    private fun beats(candidate: PlayingCard, attack: PlayingCard, trump: Suit): Boolean {
        if (candidate.suit == attack.suit) {
            return CardCatalog.rankValue(candidate.rank) > CardCatalog.rankValue(attack.rank)
        }
        return candidate.suit == trump && attack.suit != trump
    }

    private fun probabilityOfAtLeastOne(totalUnknown: Int, winningCards: Int, handCount: Int): Double {
        if (handCount <= 0 || winningCards <= 0 || totalUnknown <= 0) return 0.0
        if (handCount >= totalUnknown) return 1.0
        val nonWinning = totalUnknown - winningCards
        if (handCount > nonWinning) return 1.0
        var probabilityOfNone = 1.0
        repeat(handCount) { index ->
            probabilityOfNone *= (nonWinning - index).toDouble() / (totalUnknown - index).toDouble()
        }
        return (1.0 - probabilityOfNone).coerceIn(0.0, 1.0)
    }
}
