package cz.druhynazor

import android.app.Activity
import android.app.Application
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets

/**
 * Google Play chce, aby nové aplikace cílily na Android 16. Od Androidu 15 pak obsah
 * sahá až pod horní lištu (hodiny, baterie) a pod spodní tlačítka. Aby se nám nic
 * neschovalo, každé obrazovce tady jednou odsadíme obsah o velikost lišt a klávesnice.
 * Lišty dostanou stejnou barvu jako obrazovka pod nimi.
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(EdgeToEdge)
        registerActivityLifecycleCallbacks(UiVisible)
    }
}

/**
 * Je teď vidět kterákoli naše obrazovka? Dřív si to hlídaly jen tři obrazovky (úvod, průvodce,
 * dopisy). Když se senior z nastavení vrátil třeba do „Pro rodinu“ nebo do Zpráv, BackGuide
 * si myslel, že je pořád venku, a dál opakoval „Zmáčkněte ještě jednou šipku vlevo nahoře“.
 */
private object UiVisible : Application.ActivityLifecycleCallbacks {
    override fun onActivityResumed(activity: Activity) { BackGuide.uiShown(activity) }
    override fun onActivityPaused(activity: Activity) { BackGuide.uiVisible = false }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}

private object EdgeToEdge : Application.ActivityLifecycleCallbacks {
    override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (Build.VERSION.SDK_INT < 35) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        content.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            matchColor(v as ViewGroup)
            WindowInsets.CONSUMED
        }
        // Obrazovky si obsah často kreslí znovu (setContentView), barvu lišt pak srovnáme
        content.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View, child: View) { matchColor(parent as ViewGroup) }
            override fun onChildViewRemoved(parent: View, child: View) {}
        })
        content.requestApplyInsets()
    }

    private fun matchColor(content: ViewGroup) {
        val bg = content.getChildAt(0)?.background as? ColorDrawable ?: return
        content.setBackgroundColor(bg.color)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
