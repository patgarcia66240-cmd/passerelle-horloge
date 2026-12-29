package eu.xendev.passerelle

import android.app.Activity
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Réessaie les envois restés en attente, quand le réseau revient. */
class RenvoiJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Relais.lancer(this) { contexte ->
            var fini = false
            try {
                fini = Relais.viderAttente(contexte, programmerRenvoi = false)
            } finally {
                jobFinished(params, !fini)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}

/** Relance la surveillance après un redémarrage du téléphone ou une mise à jour de l'application. */
class DemarrageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            SurveillanceService.demarrer(context)
            Alerte.programmer(context)
        }
    }
}

/** Dit si le SMS de la mini-appli est vraiment parti. */
class SmsEnvoyeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val horloge = intent.getStringExtra("horloge")
        if (resultCode != Activity.RESULT_OK) {
            Reglages(context).noter("SMS NON envoyé à $horloge (erreur $resultCode)")
        } else if (intent.getBooleanExtra("derniere", false)) {
            Reglages(context).noter("SMS envoyé à $horloge")
        }
    }
}
