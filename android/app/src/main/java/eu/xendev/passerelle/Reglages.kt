package eu.xendev.passerelle

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Réglages et journal, dans l'espace privé de l'application. */
class Reglages(contexte: Context) {
    val prefs: SharedPreferences =
        contexte.applicationContext.getSharedPreferences("passerelle", Context.MODE_PRIVATE)

    var url: String
        get() = prefs.getString("url", null) ?: "https://xendev.eu/passerelle-horloge"
        set(v) = ecrire("url", v)
    var cle: String
        get() = prefs.getString("cle", null) ?: ""
        set(v) = ecrire("cle", v)
    var monNom: String
        get() = prefs.getString("nom", null) ?: "xen"
        set(v) = ecrire("nom", v)
    var contactsTexte: String
        get() = prefs.getString("contacts", null) ?: ""
        set(v) = ecrire("contacts", v)
    val contacts: List<Contact> get() = Regles.lireContacts(contactsTexte).first

    /** Heure de mise en route de la surveillance ; 0 = arrêtée. Les SMS plus anciens ne sont jamais relayés. */
    var surveilleDepuis: Long
        get() = prefs.getLong("surveille_depuis", 0)
        set(v) = prefs.edit().putLong("surveille_depuis", v).apply()

    /** Mini-appli : envoyer aussi le message en SMS au contact, ou seulement sur son horloge. */
    var avecSms: Boolean
        get() = prefs.getBoolean("avec_sms", true)
        set(v) = prefs.edit().putBoolean("avec_sms", v).apply()

    /** Prévenir par une notification quand un message est lu (bouton de l'horloge). */
    var avisLecture: Boolean
        get() = prefs.getBoolean("avis_lecture", false)
        set(v) = prefs.edit().putBoolean("avis_lecture", v).apply()

    /** Prévenir par une notification quand une horloge ne répond plus. */
    var alerteActive: Boolean
        get() = prefs.getBoolean("alerte", false)
        set(v) = prefs.edit().putBoolean("alerte", v).apply()

    val journal: String get() = prefs.getString("journal", null) ?: ""

    fun noter(ligne: String) = synchronized(VERROU) {
        val heure = SimpleDateFormat("dd/MM HH:mm:ss", Locale.FRANCE).format(Date())
        ecrire("journal", (listOf("$heure  $ligne") + journal.lines()).take(30).joinToString("\n").trim())
    }

    private fun ecrire(nom: String, valeur: String) = prefs.edit().putString(nom, valeur).apply()

    private companion object {
        val VERROU = Any()
    }
}
