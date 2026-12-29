package eu.xendev.passerelle

/** Un contact dont les SMS partent aussi vers une horloge. */
data class Contact(val numero: String, val horloge: String)

/** Règles sans aucune dépendance Android, testables sur un PC. */
object Regles {
    const val DUREE_MS = 3_600_000L

    /** Une ligne par contact : « 06 12 34 56 78 = gilbert ». Renvoie les contacts et les lignes incomprises. */
    fun lireContacts(texte: String): Pair<List<Contact>, List<String>> {
        val contacts = mutableListOf<Contact>()
        val erreurs = mutableListOf<String>()
        for (ligne in texte.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            val numero = ligne.substringBefore('=').trim()
            val horloge = ligne.substringAfter('=', "").trim().lowercase()
            if (chiffres(numero).length >= 9 && horloge.isNotEmpty()) contacts += Contact(numero, horloge)
            else erreurs += ligne
        }
        return contacts to erreurs
    }

    /** 06 12 34 56 78, +33 6 12 34 56 78 et 0033612345678 désignent le même numéro : on compare les 9 derniers chiffres. */
    fun memeNumero(a: String, b: String): Boolean {
        val x = chiffres(a)
        val y = chiffres(b)
        return x.length >= 9 && y.length >= 9 && x.takeLast(9) == y.takeLast(9)
    }

    /** true = accepté, false = refus définitif, null = panne passagère, à réessayer. */
    fun verdict(code: Int, corps: String): Boolean? = when {
        code == 200 && corps.contains("\"ok\":true") -> true
        // Seul un refus signé par la passerelle est définitif : si elle redémarre, c'est le site qui répond à sa place.
        code in 400..499 && corps.contains("\"erreur\"") -> false
        else -> null
    }

    /** Ce que dit la passerelle d'une horloge. [vue], [debut] et [fin] en secondes ; 0 = jamais ou pas encore. */
    data class EtatHorloge(
        val nom: String, val vue: Long, val panne: Long, val debut: Long, val fin: Long,
        val luId: Long = 0, val luLe: Long = 0, val luTexte: String = "",
    ) {
        val muette get() = panne != 0L && fin == 0L
    }

    enum class Avis { RIEN, ALERTE, RETOUR }

    /**
     * Une seule notification par coupure, une seule au retour. [connu] est le dernier événement déjà traité pour cette
     * horloge (« numéro de panne:ouverte » ou « numéro:finie »), ou null au tout premier contrôle.
     */
    fun aviser(connu: String?, h: EtatHorloge): Pair<Avis, String> {
        val nouveau = if (h.panne == 0L) "0:finie" else "${h.panne}:${if (h.muette) "ouverte" else "finie"}"
        val avis = when {
            nouveau == connu -> Avis.RIEN
            h.muette -> Avis.ALERTE
            connu == null || h.panne == 0L -> Avis.RIEN // premier contrôle : une vieille coupure terminée n'intéresse personne
            else -> Avis.RETOUR
        }
        return avis to nouveau
    }

    enum class Humeur { BIEN, ATTENTE, PROBLEME }

    /** Couleur d'une ligne du journal, d'après son texte. */
    fun humeur(ligne: String): Humeur = when {
        listOf("REFUSÉ", "NON envoyé", "raté", "Erreur", "Abandon", "bloqué", "impossible", "refusée", "ne répond plus").any { it in ligne } -> Humeur.PROBLEME
        "injoignable" in ligne || "arrêtée" in ligne -> Humeur.ATTENTE
        else -> Humeur.BIEN
    }

    private fun chiffres(s: String) = s.filter { it in '0'..'9' }
}
