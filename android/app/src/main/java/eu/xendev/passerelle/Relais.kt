package eu.xendev.passerelle

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors

/** Cœur de l'application : repère les SMS envoyés et les pousse vers la passerelle. */
object Relais {
    /** Un seul fil de travail : deux envois ne se croisent jamais. */
    private val travail = Executors.newSingleThreadExecutor()
    private const val ID_JOB = 1
    private const val ATTENTE = "attente:"

    fun lancer(contexte: Context, action: (Context) -> Unit) {
        val app = contexte.applicationContext
        travail.execute {
            try {
                action(app)
            } catch (e: Exception) {
                Reglages(app).noter("Erreur : ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    // ---------- Surveillance : lit les SMS envoyés par n'importe quelle appli SMS ----------

    /** À appeler dans le fil de travail. */
    fun relireSmsEnvoyes(contexte: Context) {
        val r = Reglages(contexte)
        val contacts = r.contacts
        if (r.surveilleDepuis == 0L || contacts.isEmpty()) return

        val maintenant = System.currentTimeMillis()
        // Au-delà d'une heure, le message n'aurait plus lieu d'être affiché.
        val depuis = maxOf(r.surveilleDepuis, maintenant - Regles.DUREE_MS)
        val vus = r.prefs.getStringSet("vus", emptySet())!!.toMutableSet()
        val nouveaux = mutableListOf<Triple<Contact, String, Long>>()

        contexte.contentResolver.query(
            Sms.CONTENT_URI,
            arrayOf(Sms._ID, Sms.ADDRESS, Sms.BODY, Sms.DATE),
            "${Sms.TYPE} = ${Sms.MESSAGE_TYPE_SENT} AND ${Sms.DATE} >= ?",
            arrayOf(depuis.toString()),
            "${Sms.DATE} ASC, ${Sms._ID} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val date = c.getLong(3)
                if (!vus.add("${c.getLong(0)}:$date")) continue
                val adresse = c.getString(1) ?: continue
                val texte = c.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                contacts.filter { Regles.memeNumero(it.numero, adresse) }
                    .forEach { nouveaux += Triple(it, texte, date) }
            }
        }
        // On oublie les SMS sortis de la fenêtre d'une heure : ils ne seront plus jamais relus.
        val aGarder = vus.filter { (it.substringAfter(':').toLongOrNull() ?: 0) >= maintenant - 2 * Regles.DUREE_MS }
        r.prefs.edit().putStringSet("vus", aGarder.toSet()).apply()

        for ((contact, texte, date) in nouveaux) {
            if (dejaEnvoyeParLaMiniAppli(r, contact.horloge, texte, date)) continue
            mettreEnAttente(r, contact.horloge, texte, date)
        }
        if (nouveaux.isNotEmpty()) viderAttente(contexte)
    }

    /** Android range aussi dans la base les SMS de la mini-appli : sans ce contrôle, ils partiraient deux fois. */
    private fun dejaEnvoyeParLaMiniAppli(r: Reglages, horloge: String, texte: String, date: Long): Boolean {
        val dernier = JSONObject(r.prefs.getString("direct:$horloge", null) ?: return false)
        return dernier.getString("texte") == texte && date - dernier.getLong("date") in -10_000L..120_000L
    }

    // ---------- Mini-appli : envoie le SMS et la requête HTTP ----------

    fun envoyerSmsEtHorloge(contexte: Context, contact: Contact, texte: String) {
        val r = Reglages(contexte)
        val maintenant = System.currentTimeMillis()
        r.prefs.edit()
            .putString("direct:${contact.horloge}", JSONObject().put("texte", texte).put("date", maintenant).toString())
            .commit() // écrit avant l'envoi : la surveillance peut réagir aussitôt
        try {
            envoyerSms(contexte, contact, texte)
        } catch (e: Exception) {
            r.noter("SMS NON envoyé à ${contact.horloge} : ${e.message}")
        }
        envoyerHorloge(contexte, contact.horloge, texte)
    }

    fun envoyerHorloge(contexte: Context, horloge: String, texte: String) {
        mettreEnAttente(Reglages(contexte), horloge, texte, System.currentTimeMillis())
        viderAttente(contexte)
    }

    private fun envoyerSms(contexte: Context, contact: Contact, texte: String) {
        @Suppress("DEPRECATION")
        val sms = if (Build.VERSION.SDK_INT >= 31) contexte.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        val parties = sms.divideMessage(texte)
        val base = (System.currentTimeMillis() % 1_000_000).toInt() * 100
        val retours = ArrayList(parties.indices.map { i ->
            val intent = Intent(contexte, SmsEnvoyeReceiver::class.java)
                .putExtra("horloge", contact.horloge)
                .putExtra("derniere", i == parties.lastIndex)
            PendingIntent.getBroadcast(contexte, base + i, intent, PendingIntent.FLAG_IMMUTABLE)
        })
        sms.sendMultipartTextMessage(contact.numero, null, parties, retours, null)
    }

    // ---------- File d'attente : un seul message par horloge, le plus récent ----------

    private fun mettreEnAttente(r: Reglages, horloge: String, texte: String, date: Long) {
        r.prefs.edit()
            .putString(ATTENTE + horloge, JSONObject().put("texte", texte).put("date", date).toString())
            .apply()
    }

    /** Envoie ce qui attend. Renvoie false s'il reste quelque chose à réessayer. */
    fun viderAttente(contexte: Context, programmerRenvoi: Boolean = true): Boolean {
        val r = Reglages(contexte)
        var toutEnvoye = true
        for ((nom, valeur) in r.prefs.all.filterKeys { it.startsWith(ATTENTE) }) {
            val horloge = nom.removePrefix(ATTENTE)
            val message = JSONObject(valeur as String)
            val texte = message.getString("texte")
            val efface = texte.trim().equals("CLEAR", ignoreCase = true)
            if (System.currentTimeMillis() - message.getLong("date") > Regles.DUREE_MS) {
                r.prefs.edit().remove(nom).apply()
                r.noter("Abandon pour $horloge : pas de réseau pendant une heure")
                continue
            }
            val corps = JSONObject().put("a", horloge).put("de", r.monNom).put("texte", texte).toString()
            val (verdict, detail) = try {
                val reponse = Http.appeler(r.url, r.cle, corps)
                Regles.verdict(reponse.code, reponse.corps) to "code ${reponse.code} ${reponse.corps.take(80)}"
            } catch (e: IOException) {
                null to (e.message ?: e.javaClass.simpleName)
            }
            when (verdict) {
                true -> r.noter(if (efface) "Horloge $horloge effacée" else "Message affiché chez $horloge")
                false -> r.noter("REFUSÉ pour $horloge : $detail")
                null -> {
                    toutEnvoye = false
                    r.noter("Passerelle injoignable pour $horloge, nouvel essai automatique ($detail)")
                }
            }
            if (verdict != null) r.prefs.edit().remove(nom).apply()
        }
        if (!toutEnvoye && programmerRenvoi) programmerRenvoi(contexte)
        return toutEnvoye
    }

    /** Android relance l'envoi dès qu'il y a du réseau, même si l'application est fermée. */
    private fun programmerRenvoi(contexte: Context) {
        contexte.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(ID_JOB, ComponentName(contexte, RenvoiJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_LINEAR)
                .setPersisted(true)
                .build(),
        )
    }
}
