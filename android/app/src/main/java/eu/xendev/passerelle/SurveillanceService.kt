package eu.xendev.passerelle

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/** Service permanent qui observe la base des SMS. Android exige une notification visible. */
class SurveillanceService : Service() {
    private val fil = Handler(Looper.getMainLooper())
    private val relire = Runnable { Relais.lancer(this, Relais::relireSmsEnvoyes) }

    private val observateur = object : ContentObserver(fil) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            // Un seul SMS provoque plusieurs signaux : on attend une seconde de calme avant de lire.
            fil.removeCallbacks(relire)
            fil.postDelayed(relire, 1_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val canal = NotificationChannel(CANAL, "Surveillance des SMS envoyés", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(canal)
        try {
            contentResolver.registerContentObserver(Uri.parse("content://sms"), true, observateur)
        } catch (e: SecurityException) {
            Reglages(this).noter("Surveillance impossible : accès aux SMS retiré")
            stopSelf()
            return
        }
        fil.post(relire) // rattrape ce qui est parti pendant un arrêt du service
    }

    /** START_STICKY : si Android coupe le service pour libérer de la mémoire, il le relance. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        passerAuPremierPlan()
        return START_STICKY
    }

    private fun passerAuPremierPlan() {
        val ouvrir = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_horloge)
            .setContentTitle("Passerelle horloge active")
            .setContentText("Les SMS envoyés aux contacts choisis s'affichent aussi sur leur horloge")
            .setContentIntent(ouvrir)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(1, notification)
            }
        } catch (e: IllegalStateException) {
            Reglages(this).noter("Android a bloqué la surveillance : ouvre l'application pour la relancer")
            stopSelf()
        }
    }

    override fun onDestroy() {
        contentResolver.unregisterContentObserver(observateur)
        fil.removeCallbacks(relire)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CANAL = "surveillance"

        /** Démarre le service si la surveillance est activée et l'accès aux SMS accordé. */
        fun demarrer(contexte: Context) {
            val r = Reglages(contexte)
            if (r.surveilleDepuis == 0L) return
            if (contexte.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
                r.noter("Surveillance impossible : accès aux SMS refusé")
                return
            }
            try {
                contexte.startForegroundService(Intent(contexte, SurveillanceService::class.java))
            } catch (e: IllegalStateException) {
                r.noter("Android a bloqué le démarrage de la surveillance : ouvre l'application")
            }
        }
    }
}
