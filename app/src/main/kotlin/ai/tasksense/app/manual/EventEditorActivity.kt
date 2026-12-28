package ai.tasksense.app.manual

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.tasksense.app.MainActivity
import ai.tasksense.app.imageimport.ImageCropActivity
import ai.tasksense.core.manual.*
import ai.tasksense.core.imageimport.ImageEventDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class EventEditorActivity:ComponentActivity() {
    override fun onResume(){super.onResume();(application as ai.tasksense.app.TaskSenseApp).setActivityVisible(true)}
    override fun onPause(){(application as ai.tasksense.app.TaskSenseApp).setActivityVisible(false);super.onPause()}
    private lateinit var model:EventEditorViewModel
    private val picker=registerForActivityResult(ActivityResultContracts.PickVisualMedia()){uri->if(uri!=null)model.selectImage(uri)}
    private val camera=registerForActivityResult(ActivityResultContracts.TakePicture()){ok->
        model.cameraFile?.let{file->if(ok)model.selectImage(model.images.uri(file),temporaryInput=file)else model.images.remove(file)}
    }
    private val crop=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        if(result.resultCode==RESULT_OK)result.data?.data?.let{uri->
            val name=result.data?.getStringExtra("cropFile")?.takeIf{it.matches(Regex("[a-zA-Z0-9-]+\\.jpg"))}
            model.selectImage(uri,preserveDigest=true,temporaryInput=name?.let{java.io.File(cacheDir,"image-import/$it")})
        }
    }
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState);window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        model=ViewModelProvider(this)[EventEditorViewModel::class.java]
        val shared=if(intent.action==Intent.ACTION_SEND&&intent.type?.startsWith("image/")==true)
            runCatching{intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)}.getOrNull()?.takeIf{it.scheme=="content"}else null
        model.initialize(intent.getStringExtra("date"),intent.getStringExtra("entityId"),shared,savedInstanceState!=null)
        setContent{ai.tasksense.app.ui.TaskSenseTheme{
            val state by model.state.collectAsStateWithLifecycle()
            BackHandler(state.busy){/* An in-flight database commit must finish before navigating away. */}
            EditorScreen(model,state,onBack={finish()},onPick={picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))},
                onCamera={runCatching{
                    model.images.remove(model.cameraFile);val file=model.images.tempFile();model.cameraFile=file
                    camera.launch(model.images.uri(file))
                }.onFailure{android.widget.Toast.makeText(this,"没有可用相机，可从相册导入",android.widget.Toast.LENGTH_LONG).show()}},
                onCrop={state.photo?.let{start->crop.launch(Intent(this,ImageCropActivity::class.java).setData(model.images.uri(start.file)))}},
                onCalendar={startActivity(Intent(this,MainActivity::class.java).putExtra("openCalendar",true).putExtra("entityId",state.savedIds.firstOrNull())
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP));finish()})
        }}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun EditorScreen(model:EventEditorViewModel,state:EditorState,onBack:()->Unit,onPick:()->Unit,onCamera:()->Unit,onCrop:()->Unit,onCalendar:()->Unit) {
    val selected=state.rows.filter{it.selected}
    val app=androidx.compose.ui.platform.LocalContext.current.applicationContext as ai.tasksense.app.TaskSenseApp
    val views by app.recognition.fusion.entities.collectAsStateWithLifecycle()
    val busy=remember(views){ai.tasksense.core.calendar.Conflicts.busy(views.map{it.entity})+ai.tasksense.core.calendar.Lessons.all(app.reminders.settingsState.value.timetable,java.time.ZoneId.systemDefault()).map{it.busy()}}
    val valid=selected.isNotEmpty()&&selected.all{EventDraftValidator.validate(it.draft).valid}
    if(state.savedIds.isNotEmpty()){
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
            Text("已保存 ${state.savedIds.size} 条日程",style=MaterialTheme.typography.headlineSmall)
            Text("已加入现有日历，按事项时间和你的提醒设置安排提醒。")
            Button(onClick=onCalendar,modifier=Modifier.testTag("editor-return-calendar")){Text("查看日历")}
        };return
    }
    Scaffold(Modifier.safeDrawingPadding(),topBar={TopAppBar(title={Text(if(state.photo!=null)"照片识别 · 人工校对"else "添加 / 编辑日程")},
        navigationIcon={TextButton(enabled=!state.busy,onClick=onBack){Text("返回")}})},bottomBar={Surface(shadowElevation=4.dp){
        Column(Modifier.fillMaxWidth().padding(12.dp)){
            if(state.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(onClick={model.save()},enabled=valid&&!state.busy,modifier=Modifier.fillMaxWidth().testTag("editor-save")){
                Text(if(state.busy)"正在处理…"else "保存 ${selected.size} 条日程")}
        }
    }}){padding->LazyColumn(Modifier.padding(padding).fillMaxSize().testTag("editor-list"),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        if(state.rows.none{it.draft.entityId!=null})item {
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedButton(enabled=!state.busy,onClick=onPick,modifier=Modifier.testTag("editor-pick")){Text("相册 / 截图")}
                OutlinedButton(enabled=!state.busy,onClick=onCamera){Text("拍照识别")}
            }
            Text("图片仅在本机处理。选择后点击识别，再逐项校对；退出清除临时图像和全文。",style=MaterialTheme.typography.bodySmall)
        }
        state.error?.let{item{Text(it,color=MaterialTheme.colorScheme.error)}}
        state.photo?.let{photo->item {
            val preview by produceState<android.graphics.Bitmap?>(null,photo.file){value=withContext(Dispatchers.IO){
                runCatching{val full=model.images.decode(photo.file);val scale=minOf(1f,900f/maxOf(full.width,full.height));
                    val small=android.graphics.Bitmap.createScaledBitmap(full,(full.width*scale).toInt().coerceAtLeast(1),(full.height*scale).toInt().coerceAtLeast(1),true)
                    if(full!==small)full.recycle();small}.getOrNull()}}
            // Compose/RenderThread can draw a disposed node for one final frame. Let GC own this bounded thumbnail.
            preview?.let{Image(it.asImageBitmap(),"本次导入图片",Modifier.fillMaxWidth().heightIn(max=280.dp))}
            Row {
                TextButton(enabled=!state.busy,onClick=onCrop){Text("裁剪 / 旋转")}
                Button(enabled=!state.busy,onClick={model.recognize()},modifier=Modifier.testTag("editor-recognize")){Text("识别为日程")}
            }
        }}
        if(state.text.isNotBlank())item {
            OutlinedTextField(state.text,{model.text(it)},enabled=!state.busy,label={Text("识别文字，可修改后重新提取")},maxLines=8,modifier=Modifier.fillMaxWidth().testTag("ocr-text"))
            TextButton(enabled=!state.busy,onClick={model.reparse()}){Text("按修改后的文字重新提取（替换草稿）")}
        }
        itemsIndexed(state.rows,key={_,row->row.draft.token}){index,row->
            DraftCard(index,row,state.busy,busy,{change->model.change(index){it.copy(draft=change)}},
                {selectedValue->model.change(index){it.copy(selected=selectedValue)}},{model.remove(index)})
        }
        item{TextButton(enabled=!state.busy&&state.rows.size<100,onClick={model.add()}){Text("＋ 新增一条候选 / 手动补充")}}
    }}
    if(state.confirmDuplicates)AlertDialog(onDismissRequest={model.dismissDuplicates()},title={Text("发现可能重复的日程")},
        text={Text("${state.duplicates} 条与同图导入或已有事项标题、时间相似。可返回取消勾选，或明确保存为独立事项；不会自动合并。")},
        confirmButton={TextButton(onClick={model.save(true)}){Text("仍保存独立事项")}},dismissButton={TextButton(onClick={model.dismissDuplicates()}){Text("返回校对")}})
}

fun categoryLabel(category:ManualCategory)=when(category){ManualCategory.TASK->"任务";ManualCategory.MEETING->"会议 / 课程";ManualCategory.PERSONAL_EVENT->"个人日程";ManualCategory.TRIP->"出行"}
@Composable private fun DraftCard(index:Int,row:ImageEventDraft,busy:Boolean,occupied:List<ai.tasksense.core.calendar.Busy>,onChange:(ManualEventDraft)->Unit,onSelect:(Boolean)->Unit,onRemove:()->Unit) {
    val d=row.draft;val checked=EventDraftValidator.validate(d)
    Card(Modifier.fillMaxWidth().testTag("draft-$index")){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row{Checkbox(row.selected,onSelect,enabled=!busy,modifier=Modifier.testTag("draft-select-$index"));Text("第 ${index+1} 条 · 已校对并选择保存",Modifier.padding(top=12.dp))}
        row.warnings.forEach{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
        Row(Modifier.horizontalScroll(rememberScrollState())){ManualCategory.entries.forEach{category->
            FilterChip(d.category==category,{onChange(d.copy(category=category))},enabled=!busy&&(d.entityId==null||(category==ManualCategory.TASK)==(d.category==ManualCategory.TASK)),label={Text(categoryLabel(category))})}}
        Field(d.title,"标题（必填）",busy,"draft-title-$index"){onChange(d.copy(title=it))}
        Row{Checkbox(d.allDay,{onChange(d.copy(allDay=it,time=if(it)""else d.time,endTime=if(it)""else d.endTime))},enabled=!busy);Text("全天 / 日期事项",Modifier.padding(top=12.dp))}
        Field(d.date,"开始 / 截止日期 yyyy-MM-dd（可留空）",busy,"draft-date-$index"){onChange(d.copy(date=it))}
        if(!d.allDay)Field(d.time,"开始 / 截止时刻 HH:mm（可留空）",busy,"draft-time-$index"){onChange(d.copy(time=it))}
        checked.event?.let{ai.tasksense.core.calendar.Conflicts.span(it,d.entityId?:d.token)}?.let{ai.tasksense.core.calendar.Conflicts.of(it,occupied)}.orEmpty().forEach{
            Text("这个时间${it.text}",color=MaterialTheme.colorScheme.error,modifier=Modifier.testTag("draft-clash-$index"))}
        Field(d.timezone,"开始 / 截止时区",busy){onChange(d.copy(timezone=it,endTimezone=if(d.endTimezone==d.timezone)it else d.endTimezone))}
        Field(d.endDate,"结束 / 抵达日期 yyyy-MM-dd（可留空）",busy){onChange(d.copy(endDate=it))}
        if(!d.allDay)Field(d.endTime,"结束 / 抵达时刻 HH:mm（可留空）",busy){onChange(d.copy(endTime=it))}
        if(d.endDate.isNotBlank()||d.category==ManualCategory.TRIP)Field(d.endTimezone,"结束 / 抵达时区",busy){onChange(d.copy(endTimezone=it))}
        Field(d.location,"地点（未知可留空）",busy,"draft-location-$index"){onChange(d.copy(location=it))}
        Field(d.requirements,"任务要求",busy){onChange(d.copy(requirements=it))}
        Field(d.materials,"需携带材料",busy,"draft-materials-$index"){onChange(d.copy(materials=it))}
        Field(d.notes,"备注",busy,"draft-notes-$index"){onChange(d.copy(notes=it))}
        if(d.category==ManualCategory.TRIP){
            Field(d.departure,"出发地 / 车站",busy){onChange(d.copy(departure=it))}
            Field(d.destination,"目的地 / 车站",busy){onChange(d.copy(destination=it))}
            Field(d.transportNumber,"车次 / 航班号",busy){onChange(d.copy(transportNumber=it))}
            Field(d.seatOrTerminal,"座席 / 航站楼",busy){onChange(d.copy(seatOrTerminal=it))}
        }
        Row{Switch(d.reminderEnabled,{onChange(d.copy(reminderEnabled=it))},enabled=!busy);Text("提醒（同时遵循全局提醒开关）",Modifier.padding(start=8.dp,top=12.dp))}
        if(d.reminderEnabled)Field(d.leadMinutes,"提前分钟数，0为准时",busy){onChange(d.copy(leadMinutes=it))}
        checked.errors.forEach{Text(it,color=MaterialTheme.colorScheme.error)}
        checked.warnings.forEach{Text(it,style=MaterialTheme.typography.bodySmall)}
        TextButton(enabled=!busy,onClick=onRemove){Text("移除这条草稿")}
    }}
}
@Composable private fun Field(value:String,label:String,busy:Boolean,tag:String="field-$label",change:(String)->Unit){
    OutlinedTextField(value,{change(it.take(2000))},enabled=!busy,label={Text(label)},modifier=Modifier.fillMaxWidth().testTag(tag),maxLines=4)
}
