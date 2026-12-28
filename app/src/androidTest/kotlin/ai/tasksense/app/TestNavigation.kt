package ai.tasksense.app

import ai.tasksense.app.ui.HomeNav
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import org.junit.rules.TestRule

/** The diagnostic pages are hidden from users now, so tests open them directly. Numbers match ToolNames. */
internal fun <R:TestRule> AndroidComposeTestRule<R,MainActivity>.page(id:Int) {
    runOnIdle{val nav=activity.nav
        if(id==8)nav.home(HomeNav.CALENDAR) else {nav.home();nav.openPage(if(id==0)HomeNav.SOURCES else HomeNav.TOOL+id)}}
    waitForIdle()
}
