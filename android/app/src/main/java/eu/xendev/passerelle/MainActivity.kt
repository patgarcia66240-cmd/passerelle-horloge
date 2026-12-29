package eu.xendev.passerelle

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** L'écran unique : état en haut, puis message, surveillance, contacts, connexion et journal. */
class MainActivity : Activity() {
    private lateinit var r: Reglages
    private val destinataires by lazy { findViewById<RadioGroup>(R.id.destinataires) }
    private val message by lazy { findViewById<EditText>(R.id.message) }
    @Suppress("UseSwitchCompatOrMaterialCode")
    private val surveiller by lazy { findViewById<Switch>(R.id.surveiller) }
    @Suppress("UseSwitchCompatOrMaterialCode")
    private val alerte by lazy { findViewById<Switch>(R.id.alerte) }
    @Suppress("UseSwitchCompatOrMaterialCode")
    private val avisLecture by lazy { findViewById<Switch>(R.id.avis_lecture) }
    private val batterie by lazy { findViewById<Button>(R.id.batterie) }
    private val listeContacts by lazy { findViewById<LinearLayout>(R.id.liste_contacts) }
    private val nom by lazy { findViewById<EditText>(R.id.nom) }
    private val url by lazy { findViewById<EditText>(R.id.url) }
    private val cle by lazy { findViewById<EditText>(R.id.cle) }
    private val carteContacts by lazy { findViewById<Carte>(R.id.carte_contacts) }
    private val carteConnexion by lazy { findViewById<Carte>(R.id.carte_connexion) }
    private val carteJournal by lazy { findViewById<Carte>(R.id.carte_journal) }

    private val suivi = SharedPreferences.OnSharedPreferenceChangeListener { _, champ ->
        if (champ == "journal" || champ == "surveille_depuis") runOnUiThread(::rafraichir)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        r = Reglages(this)
        setContentView(R.layout.activity_main)

        nom.setText(r.monNom)
        url.setText(r.url)
        cle.setText(r.cle)
        r.contacts.forEach(::ajouterLigneContact)
        if (listeContacts.childCount == 0) ajouterLigneContact(null)
        remplirDestinataires()
        destinataires.setOnCheckedChangeListener { _, _ ->
            destinataireCoche()?.let { r.prefs.edit().putString("destinataire", it.numero).apply() }
            expliquerEnvoi()
        }
        findViewById<RadioGroup>(R.id.mode).apply {
            check(if (r.avecSms) R.id.mode_sms else R.id.mode_horloge)
            setOnCheckedChangeListener { _, choix ->
                r.avecSms = choix == R.id.mode_sms
                expliquerEnvoi()
            }
        }

        // Ce qui reste à remplir s'ouvre tout seul, le reste garde l'état choisi la dernière fois.
        preparer(carteContacts, "contacts", aRemplir = r.contacts.isEmpty())
        preparer(carteConnexion, "connexion", aRemplir = r.cle.isEmpty())
        preparer(carteJournal, "journal", aRemplir = false)

        findViewById<View>(R.id.envoyer).setOnClickListener { envoyer() }
        findViewById<View>(R.id.effacer).setOnClickListener {
            contactChoisi()?.let { c ->
                dire("Effacement en cours")
                Relais.lancer(this) { Relais.envoyerHorloge(it, c.horloge, "CLEAR") }
            }
        }
        surveiller.setOnClickListener { if (surveiller.isChecked) activerSurveillance() else arreterSurveillance() }
        alerte.setOnClickListener { choisirAvis(alerte) }
        avisLecture.setOnClickListener { choisirAvis(avisLecture) }
        findViewById<View>(R.id.programmer).setOnClickListener {
            // Le dashboard gère la liste et l'annulation : inutile de tout refaire ici.
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url)))
        }
        batterie.setOnClickListener { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        findViewById<View>(R.id.choisir_contact).setOnClickListener { choisirDansLeTelephone() }
        findViewById<View>(R.id.ajouter_contact).setOnClickListener { ajouterLigneContact(null).requestFocus() }
        findViewById<View>(R.id.enregistrer_contacts).setOnClickListener { if (enregistrer()) dire("Contacts enregistrés") }
        findViewById<View>(R.id.tester).setOnClickListener { if (enregistrer()) tester() }
    }

    override fun onStart() {
        super.onStart()
        r.prefs.registerOnSharedPreferenceChangeListener(suivi)
        SurveillanceService.demarrer(this)
        Alerte.programmer(this)
        rafraichir()
        verifierHorloges()
    }

    override fun onStop() {
        r.prefs.unregisterOnSharedPreferenceChangeListener(suivi)
        super.onStop()
    }

    // ---------- Affichage ----------

    private fun rafraichir() {
        val active = r.surveilleDepuis != 0L
        val prete = r.cle.isNotEmpty() && r.contacts.isNotEmpty()
        findViewById<ImageView>(R.id.humeur).setImageResource(if (active) R.drawable.horloge_contente else R.drawable.horloge_endormie)
        findViewById<TextView>(R.id.etat).text = when {
            !prete -> "Presque prêt"
            active -> "Tes SMS sont relayés"
            else -> "Surveillance arrêtée"
        }
        val lignes = r.journal.lines().filter { it.isNotBlank() }
        findViewById<TextView>(R.id.dernier).text = when {
            !prete -> "Remplis les contacts et la connexion pour commencer."
            lignes.isEmpty() -> "Aucun message envoyé pour l'instant."
            else -> lignes.first()
        }

        surveiller.isChecked = active
        alerte.isChecked = r.alerteActive
        avisLecture.isChecked = r.avisLecture
        val epargnee = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        batterie.text = if (epargnee) "Batterie : tout est bien réglé" else "La batterie peut l'arrêter : régler"
        batterie.setTextColor(getColor(if (epargnee) R.color.vert else R.color.orange))
        batterie.compoundDrawableTintList = batterie.textColors

        val noms = r.contacts.map { afficherNom(it.horloge) }.distinct()
        carteContacts.resume = noms.joinToString().ifEmpty { "Aucun contact" }
        carteConnexion.resume = if (r.cle.isEmpty()) "Clé à renseigner" else r.url.substringAfter("://")
        carteJournal.resume = if (lignes.isEmpty()) "Vide" else "Derniers événements"
        findViewById<TextView>(R.id.journal).text = colorer(lignes)
    }

    /** Un point vert, orange ou rouge devant chaque ligne. */
    private fun colorer(lignes: List<String>): CharSequence {
        if (lignes.isEmpty()) return "Rien pour l'instant."
        val texte = SpannableStringBuilder()
        for (ligne in lignes) {
            if (texte.isNotEmpty()) texte.append("\n")
            val couleur = when (Regles.humeur(ligne)) {
                Regles.Humeur.BIEN -> R.color.vert
                Regles.Humeur.ATTENTE -> R.color.orange
                Regles.Humeur.PROBLEME -> R.color.rouge
            }
            texte.append("●  ", ForegroundColorSpan(getColor(couleur)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            texte.append(ligne)
        }
        return texte
    }

    private fun preparer(carte: Carte, nom: String, aRemplir: Boolean) {
        carte.ouvrir(aRemplir || r.prefs.getBoolean("ouverte:$nom", false))
        carte.surChangement = { r.prefs.edit().putBoolean("ouverte:$nom", it).apply() }
    }

    private fun afficherNom(horloge: String) = horloge.replaceFirstChar { it.uppercase() }

    // ---------- Contacts ----------

    /** Ajoute une ligne et renvoie son premier champ. */
    private fun ajouterLigneContact(contact: Contact?): EditText {
        val ligne = layoutInflater.inflate(R.layout.ligne_contact, listeContacts, false)
        val prenom = ligne.findViewById<EditText>(R.id.contact_horloge)
        prenom.setText(contact?.let { afficherNom(it.horloge) }.orEmpty())
        ligne.findViewById<EditText>(R.id.contact_numero).setText(contact?.numero.orEmpty())
        ligne.findViewById<View>(R.id.contact_retirer).setOnClickListener { listeContacts.removeView(ligne) }
        listeContacts.addView(ligne)
        return prenom
    }

    /** Le carnet d'adresses ne transmet que le numéro choisi : aucune autorisation d'accès aux contacts n'est nécessaire. */
    private fun choisirDansLeTelephone() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_PICK, Phone.CONTENT_URI), CHOIX_CONTACT)
        } catch (e: ActivityNotFoundException) {
            dire("Aucune application Contacts sur ce téléphone")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val choisi = data?.data
        if (requestCode != CHOIX_CONTACT || resultCode != RESULT_OK || choisi == null) return
        contentResolver.query(choisi, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return
            val numero = c.getString(1).orEmpty()
            if (Regles.lireContacts("$numero = x").first.isEmpty()) return dire("Ce numéro est trop court pour un SMS")
            // On complète d'abord une ligne qui n'a pas encore de numéro.
            val lignes = (0 until listeContacts.childCount).map(listeContacts::getChildAt)
            val libre = lignes.firstOrNull { it.findViewById<EditText>(R.id.contact_numero).text.isBlank() }
            val ligne = libre ?: ajouterLigneContact(null).parent as View
            ligne.findViewById<EditText>(R.id.contact_numero).setText(numero)
            val prenom = ligne.findViewById<EditText>(R.id.contact_horloge)
            r.prefs.edit().putString("destinataire", numero).apply() // il sera choisi une fois enregistré
            if (prenom.text.isBlank()) prenom.setText(c.getString(0).orEmpty().trim().substringBefore(' '))
            carteContacts.ouvrir(true)
            dire("Vérifie le prénom, puis touche Enregistrer")
        }
    }

    private fun lireLignesContacts(): String = (0 until listeContacts.childCount).map(listeContacts::getChildAt)
        .map { ligne ->
            val prenom = ligne.findViewById<EditText>(R.id.contact_horloge).text.toString().trim()
            val numero = ligne.findViewById<EditText>(R.id.contact_numero).text.toString().trim()
            if (prenom.isEmpty() && numero.isEmpty()) "" else "$numero = $prenom"
        }
        .filter { it.isNotEmpty() }
        .joinToString("\n")

    private fun contactChoisi(): Contact? {
        val contact = destinataireCoche()
        if (contact == null) {
            dire("Ajoute d'abord un contact")
            carteContacts.ouvrir(true, anime = true)
        }
        return contact
    }

    /** Un bouton par contact. Le dernier choisi reste sélectionné, même après avoir fermé l'application. */
    private fun remplirDestinataires() {
        val contacts = r.contacts
        val dernier = r.prefs.getString("destinataire", null).orEmpty()
        destinataires.removeAllViews()
        destinataires.clearCheck()
        val dp = resources.displayMetrics.density
        for (contact in contacts) {
            val bouton = RadioButton(this).apply {
                id = View.generateViewId()
                tag = contact
                text = afficherNom(contact.horloge)
                buttonDrawable = null
                setBackgroundResource(R.drawable.fond_pastille)
                setTextColor(getColorStateList(R.color.texte_pastille))
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                minHeight = (48 * dp).toInt()
                setPadding((16 * dp).toInt(), 0, (20 * dp).toInt(), 0)
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_contacts, 0, 0, 0)
                compoundDrawablePadding = (6 * dp).toInt()
                compoundDrawableTintList = textColors
            }
            val place = RadioGroup.LayoutParams(RadioGroup.LayoutParams.WRAP_CONTENT, RadioGroup.LayoutParams.WRAP_CONTENT)
            place.marginEnd = (8 * dp).toInt()
            destinataires.addView(bouton, place)
        }
        val rang = contacts.indexOfFirst { Regles.memeNumero(it.numero, dernier) }.coerceAtLeast(0)
        (destinataires.getChildAt(rang) as RadioButton?)?.isChecked = true
        expliquerEnvoi()
    }

    private fun destinataireCoche(): Contact? =
        destinataires.findViewById<View>(destinataires.checkedRadioButtonId)?.tag as Contact?

    /** Dit en clair où ira le message, selon le destinataire et le mode choisis. */
    private fun expliquerEnvoi() {
        val contact = destinataireCoche()
        findViewById<TextView>(R.id.detail_destinataire).text = when {
            contact == null -> "Ajoute un contact ci-dessous pour écrire sur son horloge."
            r.avecSms -> "Sur l'horloge de ${afficherNom(contact.horloge)} et en SMS au ${contact.numero}"
            else -> "Sur l'horloge de ${afficherNom(contact.horloge)} seulement, sans SMS"
        }
    }

    // ---------- Actions ----------

    private fun envoyer() {
        val contact = contactChoisi() ?: return
        val texte = message.text.toString().trim()
        if (texte.isEmpty()) return dire("Écris d'abord un message")
        val avecSms = r.avecSms
        if (avecSms && !autorise(Manifest.permission.SEND_SMS)) {
            requestPermissions(arrayOf(Manifest.permission.SEND_SMS), DEMANDE_ENVOI)
            return
        }
        message.setText("")
        dire("Envoi en cours")
        Relais.lancer(this) {
            if (avecSms) Relais.envoyerSmsEtHorloge(it, contact, texte)
            else Relais.envoyerHorloge(it, contact.horloge, texte)
        }
    }

    private fun activerSurveillance() {
        if (r.cle.isEmpty() || r.contacts.isEmpty()) {
            surveiller.isChecked = false
            carteContacts.ouvrir(r.contacts.isEmpty() || carteContacts.ouverte, anime = true)
            carteConnexion.ouvrir(r.cle.isEmpty() || carteConnexion.ouverte)
            return dire("Remplis d'abord la clé et les contacts, puis enregistre")
        }
        val demandes = mutableListOf(Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= 33) demandes += Manifest.permission.POST_NOTIFICATIONS
        if (demandes.all(::autorise)) lancerSurveillance()
        else requestPermissions(demandes.toTypedArray(), DEMANDE_SURVEILLANCE)
    }

    /** Allume ou éteint une des deux notifications. Android demande l'autorisation la première fois. */
    private fun choisirAvis(bouton: Switch) {
        if (bouton.isChecked) {
            if (r.cle.isEmpty()) {
                bouton.isChecked = false
                carteConnexion.ouvrir(true, anime = true)
                return dire("Remplis d'abord la connexion")
            }
            if (Build.VERSION.SDK_INT >= 33 && !autorise(Manifest.permission.POST_NOTIFICATIONS)) {
                bouton.isChecked = false
                val demande = if (bouton === alerte) DEMANDE_ALERTE else DEMANDE_LECTURE
                return requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), demande)
            }
        }
        if (bouton === alerte) {
            r.alerteActive = bouton.isChecked
            if (bouton.isChecked) {
                Alerte.notifier(this, "essai", "Alerte horloge activée", "C'est ici que tu seras prévenue si l'horloge ne répond plus.")
            }
        } else {
            r.avisLecture = bouton.isChecked
        }
        Alerte.programmer(this)
        verifierHorloges()
    }

    /** Montre dans la carte où en est chaque horloge. */
    private fun verifierHorloges() {
        if (r.cle.isEmpty()) return
        Relais.lancer(this) { contexte ->
            val reponse = Alerte.controler(contexte)
            val texte = reponse.fold(
                { liste ->
                    liste.joinToString("\n") { h ->
                        when {
                            h.vue == 0L -> "Horloge ${h.nom} : jamais connectée. L'alerte commencera à son premier signe."
                            h.muette -> "Horloge ${h.nom} : ne répond plus, dernier signe ${Alerte.quand(h.debut)}."
                            else -> "Horloge ${h.nom} : tout va bien, dernier signe ${Alerte.quand(h.vue)}."
                        }
                    }
                },
                { "État de l'horloge indisponible (${it.message})." },
            )
            val muette = reponse.getOrNull().orEmpty().any { it.muette }
            runOnUiThread {
                findViewById<TextView>(R.id.etat_horloges).apply {
                    text = texte
                    setTextColor(getColor(if (muette) R.color.rouge else R.color.texte_doux))
                }
            }
        }
    }

    private fun lancerSurveillance() {
        r.surveilleDepuis = System.currentTimeMillis()
        SurveillanceService.demarrer(this)
        r.noter("Surveillance activée")
    }

    private fun arreterSurveillance() {
        r.surveilleDepuis = 0
        stopService(Intent(this, SurveillanceService::class.java))
        r.noter("Surveillance arrêtée")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        when (requestCode) {
            DEMANDE_ENVOI ->
                if (autorise(Manifest.permission.SEND_SMS)) envoyer() else expliquerRefus()
            DEMANDE_ALERTE, DEMANDE_LECTURE ->
                if (autorise(Manifest.permission.POST_NOTIFICATIONS)) {
                    val bouton = if (requestCode == DEMANDE_ALERTE) alerte else avisLecture
                    bouton.isChecked = true
                    choisirAvis(bouton)
                } else {
                    dire("Autorise les notifications de Passerelle horloge dans les paramètres Android")
                }
            DEMANDE_SURVEILLANCE ->
                if (autorise(Manifest.permission.READ_SMS)) {
                    lancerSurveillance()
                } else {
                    surveiller.isChecked = false
                    expliquerRefus()
                }
        }
    }

    private fun expliquerRefus() {
        r.noter(
            "Autorisation SMS refusée. Paramètres > Applications > Passerelle horloge > menu ⋮ > " +
                "« Autoriser les paramètres restreints », puis Autorisations > SMS",
        )
        carteJournal.ouvrir(true, anime = true)
    }

    private fun enregistrer(): Boolean {
        val adresse = url.text.toString().trim().trimEnd('/')
        // 10.0.2.2 est le PC vu depuis l'émulateur. Android n'autorise cet accès sans https que dans la version de test (src/debug).
        if (!adresse.startsWith("https://") && !adresse.startsWith("http://10.0.2.2:")) {
            carteConnexion.ouvrir(true, anime = true)
            dire("L'adresse doit commencer par https://")
            return false
        }
        val texteContacts = lireLignesContacts()
        if (Regles.lireContacts(texteContacts).second.isNotEmpty()) {
            carteContacts.ouvrir(true, anime = true)
            dire("Chaque contact a besoin d'un prénom et d'un numéro complet")
            return false
        }
        r.url = adresse
        r.cle = cle.text.toString().trim()
        r.monNom = nom.text.toString().trim()
        r.contactsTexte = texteContacts
        remplirDestinataires()
        rafraichir()
        return true
    }

    /** Lit l'horloge sans rien changer à ce qu'elle affiche. */
    private fun tester() {
        val horloges = r.contacts.map { it.horloge }.distinct()
        if (horloges.isEmpty()) return dire("Ajoute au moins un contact")
        dire("Test en cours")
        Relais.lancer(this) {
            for (h in horloges) {
                val reponse = Http.appeler("${r.url}?horloge=${Uri.encode(h)}", r.cle)
                val bon = reponse.code == 200 && (reponse.corps == "null" || reponse.corps.startsWith("{\"id\""))
                val resultat = if (bon) "Test réussi pour $h" else "Test raté pour $h : code ${reponse.code} ${reponse.corps.take(80)}"
                r.noter(resultat)
                runOnUiThread { dire(resultat) }
            }
        }
    }

    private fun autorise(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun dire(texte: String) = Toast.makeText(this, texte, Toast.LENGTH_LONG).show()

    private companion object {
        const val DEMANDE_ENVOI = 1
        const val DEMANDE_SURVEILLANCE = 2
        const val CHOIX_CONTACT = 3
        const val DEMANDE_ALERTE = 4
        const val DEMANDE_LECTURE = 5
    }
}
