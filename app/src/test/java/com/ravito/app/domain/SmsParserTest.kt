package com.ravito.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ajouter ici chaque vrai SMS reçu (numéros masqués) pour verrouiller les règles de lecture.
 */
class SmsParserTest {

    private fun tx(op: Operator, body: String): SmsParser.Parsed {
        val r = SmsParser.parse(op, body)
        assertTrue("Attendu une transaction, obtenu $r", r is SmsParser.Result.Transaction)
        return (r as SmsParser.Result.Transaction).tx
    }

    @Test
    fun orangeExempleDuCahierDesCharges() {
        val t = tx(
            Operator.ORANGE,
            "Transfert de 50000 FCFA vers le 0102030405 reussi. Frais: 0 FCFA. Nouveau solde: 325000 FCFA. Ref: CI241124.0915.A12345",
        )
        assertEquals(TxStatus.SUCCESS, t.status)
        assertEquals(50_000L, t.amount)
        assertEquals(0L, t.fee)
        assertEquals(325_000L, t.balanceAfter)
        assertEquals("0102030405", t.recipientNumber)
        assertEquals("CI241124.0915.A12345", t.reference)
        assertNull(t.recipientName)
    }

    @Test
    fun orangeAvecAccentsEtEspaces() {
        val t = tx(
            Operator.ORANGE,
            "Transfert de 25 000 FCFA vers le 07 48 86 96 03 réussi. Frais : 250 FCFA. Nouveau solde : 1 200 500 FCFA. Réf : CI241124.1402.B67890.",
        )
        assertEquals(25_000L, t.amount)
        assertEquals(250L, t.fee)
        assertEquals(1_200_500L, t.balanceAfter)
        assertEquals("0748869603", t.recipientNumber)
        assertEquals("CI241124.1402.B67890", t.reference)
    }

    @Test
    fun mtnAvecNomEtIndicatif() {
        val t = tx(
            Operator.MTN,
            "Vous avez transfere 10000 FCFA a JEAN KOUASSI (2250505060708) le 2026-11-24 10:12:01. Frais 100 FCFA. Votre nouveau solde: 90000 FCFA. ID transaction: 8812345678.",
        )
        assertEquals(10_000L, t.amount)
        assertEquals(100L, t.fee)
        assertEquals(90_000L, t.balanceAfter)
        assertEquals("0505060708", t.recipientNumber)
        assertEquals("JEAN KOUASSI", t.recipientName)
        assertEquals("8812345678", t.reference)
    }

    @Test
    fun moovEnvoi() {
        val t = tx(
            Operator.MOOV,
            "Vous avez envoye 15000 FCFA au 0102030405. Frais: 0 FCFA. Nouveau solde: 45000 FCFA. Ref: MV241124ABC123",
        )
        assertEquals(15_000L, t.amount)
        assertEquals("0102030405", t.recipientNumber)
        assertEquals(45_000L, t.balanceAfter)
        assertEquals("MV241124ABC123", t.reference)
    }

    @Test
    fun waveNotification() {
        val t = tx(Operator.WAVE, "Vous avez envoyé 5.000F à Awa Koné (07 07 08 09 10)")
        assertEquals(5_000L, t.amount)
        assertEquals("0707080910", t.recipientNumber)
        assertEquals("Awa Koné", t.recipientName)
    }

    @Test
    fun waveSansNumero() {
        val t = tx(Operator.WAVE, "Vous avez envoyé 12 500F à Boutique Yao")
        assertEquals(12_500L, t.amount)
        assertEquals("Boutique Yao", t.recipientName)
    }

    @Test
    fun depotAgent() {
        val t = tx(
            Operator.ORANGE,
            "Vous avez effectue un depot de 20000 FCFA au 0707080910. Nouveau solde: 100000 FCFA. Ref: CI2411.X1",
        )
        assertEquals(TxKind.DEPOSIT, t.kind)
        assertEquals(20_000L, t.amount)
    }

    @Test
    fun echecMarqueEchoue() {
        val t = tx(Operator.ORANGE, "Echec du transfert de 50000 FCFA vers le 0102030405. Solde insuffisant.")
        assertEquals(TxStatus.FAILED, t.status)
        assertEquals(50_000L, t.amount)
    }

    @Test
    fun argentRecuEnregistreCommeUv() {
        val t = tx(
            Operator.ORANGE,
            "Vous avez recu un transfert de 30000 FCFA du 0707080910. Nouveau solde: 355000 FCFA. Ref: CI2411.Y1",
        )
        assertEquals(TxKind.RECEIVED, t.kind)
        assertEquals(30_000L, t.amount)
        assertEquals("0707080910", t.recipientNumber)
        assertEquals(355_000L, t.balanceAfter)
        val t2 = tx(Operator.WAVE, "Awa Koné vous a envoyé 2.000F")
        assertEquals(TxKind.RECEIVED, t2.kind)
        assertEquals(2_000L, t2.amount)
    }

    /** Format réel d'un SMS « WAVE CI » de réception (nom, numéro et montants fictifs). */
    @Test
    fun waveSmsRecu() {
        val t = tx(
            Operator.WAVE,
            "Vous avez recu 2.000F De KOUASSI A JEAN (0701000005) 24/11/2026 à 10h05 Nouveau solde: 15.500F  +infos: 1315 Avec UBA TBX3KWPDMUA4F9MLV",
        )
        assertEquals(TxKind.RECEIVED, t.kind)
        assertEquals(2_000L, t.amount)
        assertEquals("0701000005", t.recipientNumber)
        assertEquals(15_500L, t.balanceAfter)
    }

    @Test
    fun argentRecuQuiNestPasUnTransfertIgnore() {
        val r = SmsParser.parse(Operator.ORANGE, "Vous avez recu un remboursement de 500 FCFA. Nouveau solde: 1000 FCFA.")
        assertEquals(SmsParser.Result.Ignored(SmsParser.IgnoreReason.RECEIVED), r)
    }

    /** Format réel des SMS MTN CI (expéditeur « MobileMoney »), numéros et montants modifiés. */
    @Test
    fun mtnTransfertReel() {
        val t = tx(
            Operator.MTN,
            "Vous avez transfere 30000 FCFA au 2250501000001 le 24-11-2026 07:45:34. Votre nouveau solde est de: 1450000 FCFA. ID Transaction: 10000000001.",
        )
        assertEquals(TxKind.TRANSFER, t.kind)
        assertEquals(TxStatus.SUCCESS, t.status)
        assertEquals(30_000L, t.amount)
        assertEquals("0501000001", t.recipientNumber)
        assertEquals(1_450_000L, t.balanceAfter)
        assertEquals("10000000001", t.reference)
        assertNull(t.fee)

        val t2 = tx(
            Operator.MTN,
            "Vous avez transfere 100000 FCFA au 2250501000002 le 24-11-2026 09:32:55. Votre nouveau solde est de: 1110000 FCFA. ID Transaction: 10000000002.",
        )
        assertEquals(100_000L, t2.amount)
        assertEquals("0501000002", t2.recipientNumber)
        assertEquals(1_110_000L, t2.balanceAfter)
    }

    @Test
    fun mtnExpediteur() {
        val senders = mapOf(Operator.MTN to Operator.MTN.defaultSenders, Operator.ORANGE to Operator.ORANGE.defaultSenders)
        assertEquals(Operator.MTN, Operator.matchSender("MobileMoney", senders))
    }

    @Test
    fun codeEtPromoIgnores() {
        assertTrue(SmsParser.parse(Operator.ORANGE, "Votre code de confirmation est 123456. Ne le partagez pas.") is SmsParser.Result.Ignored)
        assertTrue(SmsParser.parse(Operator.ORANGE, "PROMO! Gagnez 1000 FCFA de bonus pour 3 operations aujourd'hui") is SmsParser.Result.Ignored)
        assertTrue(SmsParser.parse(Operator.ORANGE, "Votre solde est de 12000 FCFA.") is SmsParser.Result.Ignored)
    }

    @Test
    fun formatInconnuAVerifier() {
        val r = SmsParser.parse(Operator.ORANGE, "Operation 4500 FCFA effectuee vers 0102030405 le 24/11")
        assertTrue("Attendu À vérifier, obtenu $r", r is SmsParser.Result.Unrecognized)
        assertEquals(4_500L, (r as SmsParser.Result.Unrecognized).hint.amount)
    }

    @Test
    fun dedupParReference() {
        val a = SmsParser.dedupKey(Operator.ORANGE, "ci2411.a1", "x")
        val b = SmsParser.dedupKey(Operator.ORANGE, "CI2411.A1", "y")
        assertEquals(a, b)
        val c = SmsParser.dedupKey(Operator.ORANGE, null, "Transfert de 100 F", "20261124")
        val d = SmsParser.dedupKey(Operator.ORANGE, null, "Transfert  de 100 F", "20261124")
        assertEquals(c, d)
        assertNotEquals(c, SmsParser.dedupKey(Operator.ORANGE, null, "Transfert de 100 F", "20261125"))
    }

    @Test
    fun reconnaissanceExpediteur() {
        val senders = Operator.entries.associateWith { it.defaultSenders }
        assertEquals(Operator.ORANGE, Operator.matchSender("OrangeMoney", senders))
        assertEquals(Operator.ORANGE, Operator.matchSender("Orange Money CI", senders))
        assertEquals(Operator.MTN, Operator.matchSender("MobileMoney", senders))
        assertEquals(Operator.MOOV, Operator.matchSender("MoovMoney", senders))
        assertEquals(Operator.WAVE, Operator.matchSender("WAVE", senders))
        assertNull(Operator.matchSender("+2250707080910", senders))
        assertNull(Operator.matchSender("Orange", senders))
    }

    // ---- MTN : messages vus chez un client en production (numéros et références masqués) ----

    @Test
    fun mtnAchatsDeForfaitsIgnores() {
        listOf(
            "Achat groupe de 500F - 1Go + 60mins -2j Montant: 500FCFA via MoMo au 2250500000001 a ete effectue avec succes.Balance: 1042318FCFA.Commission 0FCFA  en attente : Solde de la commission : 1129 FCFA . ID de transaction: 10000000001.",
            "Achat groupe de 300mins -7J  Montant: 1000FCFA via MoMo au 2250500000002 a ete effectue avec succes.ID de transaction: 10000000002.Balance: 50000FCFA.",
            "Le paiement de 500 FCFA a BundleByPOS a ete effectue avec succes le 11-12-2026 15:48:16. Code:  Frais: 0 FCFA. Trx ID: 10000000003.Tous vos transferts d'argent sont GRATUITS avec MTN MoMo.",
            "Le paiement de 1000 FCFA de credit de communication MTN au 2250500000004 a ete effectue avec succes. Solde: 20000 FCFA Transaction 10000000004.",
            "Le paiement de 500 FCFA a BundleByPOS a echoue 11-12-2026 15:48:16. Code: . ID Transaction: 10000000005.",
        ).forEach { body ->
            val r = SmsParser.parse(Operator.MTN, body)
            assertTrue("Doit être ignoré : $body -> $r", r is SmsParser.Result.Ignored)
        }
    }

    @Test
    fun mtnDemandeEnCoursEtTransfertEntrantEchoueIgnores() {
        listOf(
            "Cher client, la demande de renvoi de fond du montant de 15000 FCFA vers le (2250500000006) est en cours de traitement. MoMo vous remercie.",
            "Le transfert de 50000 FCFA vers votre compte a echoue. Expediteur: JEAN KOUASSI. DATE: 2026-12-10 10:00:00. Transaction Id: 10000000007. Vous devez faire une nouvelle demande.",
        ).forEach { body ->
            val r = SmsParser.parse(Operator.MTN, body)
            assertTrue("Doit être ignoré : $body -> $r", r is SmsParser.Result.Ignored)
        }
    }

    @Test
    fun mtnTransfertFormatCourt() {
        val t = tx(
            Operator.MTN,
            "Transfert 15000 FCFA a 2250500000008 le 10-12-2026 09:12:30. Solde: 5000 FCFA. ID: 10000000008. Pour l'annuler : *133# opt 6 puis 1.",
        )
        assertEquals(TxKind.TRANSFER, t.kind)
        assertEquals(TxStatus.SUCCESS, t.status)
        assertEquals(15_000L, t.amount)
        assertEquals(5_000L, t.balanceAfter)
        assertEquals("0500000008", t.recipientNumber)
    }

    @Test
    fun mtnEnvoiClassiqueToujoursReconnu() {
        val t = tx(
            Operator.MTN,
            "Vous avez transfere 40000 FCFA au 2250500000009 le 11-12-2026 18:43:57. Votre nouveau solde est de: 7318 FCFA. ID Transaction: 10000000009.",
        )
        assertEquals(40_000L, t.amount)
        assertEquals("0500000009", t.recipientNumber)
        val r = SmsParser.parse(Operator.MTN, "Vous avez recu 410000 FCFA de la part du 2250500000010 sur votre compte marchand Mobile Money le 11-12-2026 12:14:09. Votre nouveau solde est de: 1192818 FCFA. ID Transaction: 10000000010.")
        assertTrue(r is SmsParser.Result.Transaction && r.tx.kind == TxKind.RECEIVED && r.tx.amount == 410_000L)
    }
}
