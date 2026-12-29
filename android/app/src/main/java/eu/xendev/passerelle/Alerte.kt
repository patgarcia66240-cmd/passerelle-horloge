package eu.xendev.passerelle

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Prévient quand une horloge ne répond plus, et quand un message est lu. C'est la passerelle qui détecte la coupure (15 minutes sans signe) ;
 * le téléphone lui demande l'état toutes les 15 minutes, la fréquence la plus courte qu'Android accepte pour une tâche de fond.
 */
object Alerte {
    private const val ID_JOB = 2
    private const val CANAL = "alerte_horloge"
    private const val CANAL_LECTURE = "message_lu"
    private const val PERIODE_MS = 15 * 60_000L

    fun programmer(contexte: Context) {
        val jobs = contexte.getSystemService(JobScheduler::class.java)
        val r = Reglages(contexte)
        if (!r.alerteActive && !r.avisLecture) return jobs.cancel(ID_JOB)
        if (jobs.getPendingJob(ID_JOB) != null) return // déjà en place : le reprogrammer relancerait l'attente
        jobs.schedule(
            JobInfo.Builder(ID_JOB, ComponentName(contexte, AlerteJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIODE_MS)
                .setPersisted(true)
                .build(),
        )
    }

    /** À appeler dans le fil de travail. Renvoie l'état des horloges, et notifie si quelque chose a changé. */
    fun controler(contexte: Context): Result<List<Regles.EtatHorloge>> {
        val r = Reglages(contexte)
        val horloges = try {
            val reponse = Http.appeler("${r.url}/alertes", r.cle)
            if (reponse.code != 200) return Result.failure(IOException(if (reponse.code == 401) "clé refusée" else "code ${reponse.code}"))
            lire(reponse.corps)
        } catch (e: IOException) {
            return Result.failure(e)
        } catch (e: JSONException) {
            return Result.failure(IOException("réponse inattendue"))
        }
        for (h in horloges) {
            if (r.alerteActive) traiter(contexte, r, h)
            if (r.avisLecture) signalerLecture(contexte, r, h)
        }
        return Result.success(horloges)
    }

    private fun lire(corps: String): List<Regles.EtatHorloge> {
        val liste = JSONObject(corps).getJSONArray("horloges")
        return (0 until liste.length()).map { i ->
            val h = liste.getJSONObject(i)
            val panne = h.optJSONObject("panne")
            val lecture = h.optJSONObject("lecture")
            Regles.EtatHorloge(
                h.getString("nom"), h.optLong("vue"), panne?.optLong("id") ?: 0, panne?.optLong("debut") ?: 0, panne?.optLong("fin") ?: 0,
                lecture?.optLong("id") ?: 0, lecture?.optLong("lu_le") ?: 0, lecture?.optString("texte").orEmpty(),
            )
        }
    }

    private fun traiter(contexte: Context, r: Reglages, h: Regles.EtatHorloge) {
        val cle = "panne:${h.nom}"
        val (avis, nouveau) = Regles.aviser(r.prefs.getString(cle, null), h)
        r.prefs.edit().putString(cle, nouveau).commit() // écrit avant de notifier : jamais deux fois la même alerte
        when (avis) {
            Regles.Avis.RIEN -> return
            Regles.Avis.ALERTE -> {
                notifier(contexte, h.nom, "L'horloge ${h.nom} ne répond plus", "Dernier signe ${quand(h.debut)}. Vérifie sa prise et le Wi-Fi.")
                r.noter("L'horloge ${h.nom} ne répond plus (dernier signe ${quand(h.debut)})")
            }
            Regles.Avis.RETOUR -> {
                notifier(contexte, h.nom, "L'horloge ${h.nom} répond de nouveau", "Coupée ${quand(h.debut)}, revenue ${quand(h.fin)}.")
                r.noter("L'horloge ${h.nom} répond de nouveau")
            }
        }
    }

    /** Une notification par message lu. Au tout premier contrôle, on retient seulement le dernier déjà lu. */
    private fun signalerLecture(contexte: Context, r: Reglages, h: Regles.EtatHorloge) {
        val cle = "lu:${h.nom}"
        val connu = r.prefs.getLong(cle, -1)
        if (h.luId == connu) return
        r.prefs.edit().putLong(cle, h.luId).commit()
        if (connu == -1L || h.luId == 0L) return
        notifier(contexte, "lu:${h.nom}", "Message lu ${quand(h.luLe)}", "« ${h.luTexte} »", CANAL_LECTURE)
        r.noter("Message lu ${quand(h.luLe)} sur l'horloge ${h.nom}")
    }

    /** Une notification par horloge : le retour à la normale remplace l'alerte. */
    fun notifier(contexte: Context, horloge: String, titre: String, texte: String, canal: String = CANAL) {
        val gestion = contexte.getSystemService(NotificationManager::class.java)
        gestion.createNotificationChannel(
            if (canal == CANAL) NotificationChannel(canal, "Horloge qui ne répond plus", NotificationManager.IMPORTANCE_HIGH)
            else NotificationChannel(canal, "Message lu", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val ouvrir = PendingIntent.getActivity(
            contexte, 0, Intent(contexte, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        gestion.notify(
            "horloge:$horloge", 2,
            Notification.Builder(contexte, canal)
                .setSmallIcon(R.drawable.ic_horloge)
                .setContentTitle(titre)
                .setContentText(texte)
                .setStyle(Notification.BigTextStyle().bigText(texte))
                .setContentIntent(ouvrir)
                .setAutoCancel(true)
                .build(),
        )
    }

    fun quand(secondes: Long): String {
        val jour = SimpleDateFormat("dd/MM", Locale.FRANCE)
        val date = Date(secondes * 1000)
        val heure = SimpleDateFormat("HH:mm", Locale.FRANCE).format(date)
        return if (jour.format(date) == jour.format(Date())) "à $heure" else "le ${jour.format(date)} à $heure"
    }
}

class AlerteJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Relais.lancer(this) { contexte ->
            try {
                Alerte.controler(contexte)
            } finally {
                jobFinished(params, false) // en cas d'échec, le prochain passage périodique suffit
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}
