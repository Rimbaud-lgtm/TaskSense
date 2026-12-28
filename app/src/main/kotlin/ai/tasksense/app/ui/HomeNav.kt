package ai.tasksense.app.ui

import android.os.Bundle
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect

/** Where the user is. Plain state: moving around never waits for storage. */
class HomeNav {
    var tab by mutableIntStateOf(TODAY)
    val pages=mutableStateListOf<String>()
    var detail by mutableStateOf<String?>(null);private set
    var detailFrom by mutableStateOf<Rect?>(null);private set
    var detailAction by mutableStateOf<String?>(null)
    var candidate by mutableStateOf<String?>(null)
    var candidateAction by mutableStateOf<String?>(null)
    var adding by mutableStateOf(false)
    /** A lesson from the timetable. It is not a stored event, so it opens a small dialog instead of a page. */
    var lesson by mutableStateOf<String?>(null)
    var sharedText by mutableStateOf<String?>(null)
    val covered get()=pages.isNotEmpty()||detail!=null
    fun openPage(page:String){if(pages.lastOrNull()!=page)pages+=page}
    fun openDetail(id:String,from:Rect?=null,action:String?=null){if(ai.tasksense.core.calendar.Lessons.isLesson(id)){lesson=id;return};detailFrom=from;detailAction=action;detail=id}
    fun closeDetail(){detail=null;detailAction=null}
    fun openCandidate(id:String,action:String?=null){candidateAction=action;candidate=id}
    fun home(target:Int=TODAY){pages.clear();closeDetail();candidate=null;adding=false;lesson=null;tab=target}
    val canGoBack get()=covered||tab!=TODAY
    fun back(){when{detail!=null->closeDetail();pages.isNotEmpty()->{if(pages.last()==INPUT)sharedText=null;pages.removeAt(pages.lastIndex)};else->tab=TODAY}}
    fun save(out:Bundle){out.putInt("nav-tab",tab);out.putStringArrayList("nav-pages",ArrayList(pages));out.putString("nav-detail",detail)}
    fun restore(saved:Bundle){tab=saved.getInt("nav-tab",TODAY);pages.clear();pages+=saved.getStringArrayList("nav-pages").orEmpty();detail=saved.getString("nav-detail")}
    companion object {
        const val TODAY=0;const val CALENDAR=1;const val REVIEW=2
        const val SETTINGS="settings";const val CAPTURE="capture";const val SOURCES="sources";const val PRIVACY="privacy"
        const val BACKGROUND="background";const val ARCHIVE="archive";const val ABOUT="about";const val INPUT="input";const val WRAP="wrap";const val TIMETABLE="timetable"
        const val TOOLS="tools";const val TOOL="tool-"
    }
}
