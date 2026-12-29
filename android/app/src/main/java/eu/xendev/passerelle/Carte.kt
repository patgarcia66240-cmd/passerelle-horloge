package eu.xendev.passerelle

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Carte avec pastille de couleur, titre et résumé. Si elle est repliable, toucher l'en-tête l'ouvre ou la ferme. */
class Carte(contexte: Context, attrs: AttributeSet) : LinearLayout(contexte, attrs) {
    private val contenu = LinearLayout(contexte)
    private val entete: View
    private val chevron: ImageView
    private val vueResume: TextView
    private val repliable: Boolean

    /** Appelé quand la personne ouvre ou ferme la carte. */
    var surChangement: ((Boolean) -> Unit)? = null

    var ouverte = true
        private set

    var resume: String = ""
        set(valeur) {
            field = valeur
            vueResume.text = valeur
            vueResume.visibility = if (valeur.isEmpty()) GONE else VISIBLE
        }

    init {
        orientation = VERTICAL
        setBackgroundResource(R.drawable.fond_carte)
        clipToOutline = true
        elevation = dp(2).toFloat()
        entete = inflate(contexte, R.layout.carte_entete, null)
        chevron = entete.findViewById(R.id.carte_chevron)
        vueResume = entete.findViewById(R.id.carte_resume)

        val a = contexte.obtainStyledAttributes(attrs, R.styleable.Carte)
        repliable = a.getBoolean(R.styleable.Carte_repliable, false)
        entete.findViewById<TextView>(R.id.carte_titre).text = a.getString(R.styleable.Carte_titre)
        entete.findViewById<ImageView>(R.id.carte_icone).apply {
            setImageDrawable(a.getDrawable(R.styleable.Carte_icone))
            background = GradientDrawable().apply {
                cornerRadius = dp(13).toFloat()
                setColor(a.getColor(R.styleable.Carte_teinte, 0))
            }
        }
        a.recycle()

        contenu.orientation = VERTICAL
        contenu.setPadding(dp(16), dp(2), dp(16), dp(16))
        chevron.visibility = if (repliable) VISIBLE else GONE
        if (repliable) {
            val fond = contexte.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            entete.background = fond.getDrawable(0)
            fond.recycle()
            entete.setOnClickListener {
                ouvrir(!ouverte, anime = true)
                surChangement?.invoke(ouverte)
            }
        }
    }

    /** Les vues écrites dans le fichier de mise en page passent dans la partie repliable. */
    override fun onFinishInflate() {
        super.onFinishInflate()
        val enfants = (0 until childCount).map(::getChildAt)
        removeAllViews()
        val large = { LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT) }
        addView(entete, large())
        addView(contenu, large())
        enfants.forEach(contenu::addView)
        ouvrir(true)
    }

    fun ouvrir(oui: Boolean, anime: Boolean = false) {
        if (anime) TransitionManager.beginDelayedTransition(rootView as ViewGroup, AutoTransition().setDuration(180))
        ouverte = oui
        contenu.visibility = if (oui) VISIBLE else GONE
        chevron.animate().rotation(if (oui) 180f else 0f).setDuration(if (anime) 180 else 0).start()
        if (repliable && Build.VERSION.SDK_INT >= 30) entete.stateDescription = if (oui) "Ouvert" else "Fermé"
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
