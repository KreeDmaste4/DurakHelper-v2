package com.durakhelper.app.engine

import org.junit.Assert.*
import org.junit.Test

class CardEngineTest {
    @Test fun allSupportedDeckSizesHaveCorrectCardCount() {
        CardCatalog.supportedDeckSizes.forEach { size ->
            assertEquals(size, CardCatalog.cards(size).size)
        }
    }

    @Test fun deck36StartsAtSix() {
        val cards = CardCatalog.cards(36)
        assertTrue(cards.any { it.rank == "6" })
        assertFalse(cards.any { it.rank == "5" })
        assertEquals(36, cards.size)
    }

    @Test fun movingCardLeavesItInOnlyOneZone() {
        val ledger = CardLedger(36)
        val card = PlayingCard("A", Suit.HEARTS)
        ledger.put(card, CardZone.HAND)
        ledger.put(card, CardZone.DISCARDED)
        assertTrue(ledger.cardsIn(CardZone.HAND).isEmpty())
        assertEquals(listOf(card), ledger.cardsIn(CardZone.DISCARDED))
    }

    @Test fun unknownCountExcludesHandTableAndDiscarded() {
        val ledger = CardLedger(24)
        ledger.put(PlayingCard("A", Suit.HEARTS), CardZone.HAND)
        ledger.put(PlayingCard("K", Suit.CLUBS), CardZone.TABLE)
        ledger.put(PlayingCard("Q", Suit.DIAMONDS), CardZone.DISCARDED)
        val result = ledger.analyze(listOf(6, 6), Suit.SPADES, null)
        assertEquals(21, result.unknownCount)
        assertEquals(3, result.knownCount)
        assertEquals(9, result.estimatedDrawPile)
    }

    @Test fun knownWinningCardInOpponentHandMakesChanceCertain() {
        val ledger = CardLedger(36)
        val attack = PlayingCard("A", Suit.CLUBS)
        val knownTrump = PlayingCard("K", Suit.SPADES)
        ledger.put(attack, CardZone.TABLE)
        ledger.put(knownTrump, CardZone.OPPONENT_1)
        val result = ledger.analyze(listOf(6, 6), Suit.SPADES, attack)
        assertEquals(1.0, result.opponents.first().chanceToBeat!!, 0.0)
        assertEquals(listOf(knownTrump), result.opponents.first().knownBeatingCards)
        assertEquals(23, result.estimatedDrawPile)
    }

    @Test fun attackAdvisorPrefersAnAttackThatCannotBeBeaten() {
        val lowRisk = PlayingCard("9", Suit.HEARTS)
        val highRisk = PlayingCard("A", Suit.CLUBS)
        val hand = listOf(highRisk, lowRisk)
        val known = CardCatalog.cards(24).toSet()
        val suggestions = MoveAdvisor.recommendAttacks(
            hand = hand,
            deckSize = 24,
            knownCards = known,
            knownOpponentCards = emptyList(),
            opponentHandCount = 1,
            trump = Suit.SPADES
        )
        assertEquals(lowRisk, suggestions.first().card)
        assertEquals(0.0, suggestions.first().chanceOpponentCanBeat, 0.0)
    }

    @Test fun knownOpponentBeaterMakesAttackRiskOneHundredPercent() {
        val attack = PlayingCard("9", Suit.HEARTS)
        val knownBeater = PlayingCard("10", Suit.HEARTS)
        val ownHand = setOf(attack)
        val opponentHand = listOf(knownBeater)
        val suggestions = MoveAdvisor.recommendAttacks(
            hand = ownHand,
            deckSize = 24,
            knownCards = ownHand + opponentHand,
            knownOpponentCards = opponentHand,
            opponentHandCount = 1,
            trump = Suit.SPADES
        )
        assertEquals(1.0, suggestions.single().chanceOpponentCanBeat, 0.0)
    }

    @Test fun defenseAdvisorUsesLowestNonTrumpBeforeTrump() {
        val attack = PlayingCard("8", Suit.HEARTS)
        val hand = listOf(
            PlayingCard("6", Suit.SPADES),
            PlayingCard("9", Suit.HEARTS),
            PlayingCard("10", Suit.HEARTS)
        )
        val defenses = MoveAdvisor.recommendDefenses(hand, attack, Suit.SPADES)
        assertEquals(listOf(hand[1], hand[2], hand[0]), defenses)
    }

    @Test fun trumpBeatsNonTrumpButNotHigherTrumpOnlyBySuitRule() {
        val ledger = CardLedger(36)
        val attack = PlayingCard("A", Suit.CLUBS)
        ledger.put(attack, CardZone.TABLE)
        val result = ledger.analyze(listOf(6), Suit.SPADES, attack)
        // In a 36-card deck, all six spades are trump and beat a non-trump ace.
        assertEquals(9, result.opponents.single().beatingCardCount)
    }
}
