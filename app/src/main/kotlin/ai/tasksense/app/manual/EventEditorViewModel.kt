package ai.tasksense.app.manual

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import ai.tasksense.app.TaskSenseApp
import ai.tasksense.app.imageimport.*
import ai.tasksense.core.SourceKind
import ai.tasksense.core.imageimport.*
import ai.tasksense.core.manual.*
import ai.tasksense.core.recognition.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class EditorState(val initialized:Boolean=false,val busy:Boolean=false,val photo:PreparedImage?=null,
    val rows:List<ImageEventDraft> = emptyList(),val text:String="",val error:String?=null,
    val savedIds:List<String> = emptyList(),val duplicates:Int=0,val confirmDuplicates:Boolean=false)
class EventEditorViewModel(application:Application):AndroidViewModel(application) {
    private val app=application as TaskSenseApp
    val images=ImageImportRepository(application)
    private val _state=MutableStateFlow(EditorState());val state=_state.asStateFlow()
    var cameraFile:File?=null
    private val owned=java.util.concurrent.CopyOnWriteArrayList<File>()
    private val extractor=ImageEventExtractor()
    private var disposed=false
    fun initialize(date:String?,entityId:String?,image:Uri?,restored:Boolean) {
        if(_state.value.initialized)return
        _state.update{it.copy(initialized=true)}
        if(entityId!=null)job {
            app.awaitReminderReady()
            val entity=app.database.events().canonical(entityId)?.let(app.recognition.fusion::snapshot)?:error("missing")
            val e=entity.event;val s=e.schedule;val start=e.task?.deadline?:e.meeting?.scheduledTime;val end=s?.end
            val preference=app.reminders.preference(entityId)
            val draft=ManualEventDraft(entityId=entityId,expectedRevision=entity.revision,
                source=if(entity.members.first().result.sourceKind==SourceKind.IMAGE_IMPORT)SourceKind.IMAGE_IMPORT else SourceKind.MANUAL,
                category=s?.category?:if(e.type==EntityType.TASK)ManualCategory.TASK else ManualCategory.MEETING,title=e.title,
                date=start?.date?.toString().orEmpty(),time=start?.time?.format(DateTimeFormatter.ofPattern("HH:mm")).orEmpty(),
                endDate=end?.date?.toString().orEmpty(),endTime=end?.time?.format(DateTimeFormatter.ofPattern("HH:mm")).orEmpty(),
                timezone=start?.timezone?:ZoneId.systemDefault().id,endTimezone=end?.timezone?:start?.timezone?:ZoneId.systemDefault().id,
                allDay=s?.allDay?:false,location=s?.location?:e.meeting?.location.orEmpty(),requirements=s?.requirements?:e.task?.requirements.orEmpty(),
                materials=s?.materials?:e.task?.materials.orEmpty().joinToString("、"),notes=s?.notes.orEmpty(),
                departure=s?.departure.orEmpty(),destination=s?.destination.orEmpty(),transportNumber=s?.transportNumber.orEmpty(),seatOrTerminal=s?.seatOrTerminal.orEmpty(),
                reminderEnabled=preference.enabled,leadMinutes=(preference.leadMinutes?:15).toString())
            _state.update{it.copy(rows=listOf(ImageEventDraft(draft,emptyList(),true)))}
        } else if(image!=null)selectImage(image)
        else _state.update{it.copy(rows=listOf(ImageEventDraft(ManualEventDraft(date=date.orEmpty()),emptyList(),true)),
            error=if(restored)"上次未保存的草稿已清除，请重新填写；已保存的日程仍在日历中"else null)}
    }
    private fun job(action:suspend ()->Unit) {
        if(_state.value.busy)return
        _state.update{it.copy(busy=true,error=null,confirmDuplicates=false)}
        viewModelScope.launch(Dispatchers.IO){
            try{action()}catch(e:CancellationException){throw e}catch(_:OutOfMemoryError){_state.update{it.copy(error="图片过大，请缩小后重试")}}
            catch(_:Exception){_state.update{it.copy(error="操作未完成：请检查图片格式、访问权限、输入字段或事项是否已变更，再重试")}}
            finally{_state.update{it.copy(busy=false)};if(disposed)cleanup()}
        }
    }
    fun selectImage(uri:Uri,preserveDigest:Boolean=false,temporaryInput:File?=null)=job {
        val photo=try{images.prepare(uri)}finally{images.remove(temporaryInput)};owned+=photo.file
        val old=_state.value.photo
        _state.update{it.copy(photo=if(preserveDigest)photo.copy(digest=old?.digest?:photo.digest)else photo,rows=emptyList(),text="")}
        images.remove(old?.file)
    }
    fun recognize()=job {
        val photo=requireNotNull(_state.value.photo)
        val bitmap=images.decode(photo.file)
        val lines=try{ai.tasksense.app.recognition.InferenceBudget.ocr{MlKitChineseOcrEngine().use{it.recognize(bitmap)}}}finally{bitmap.recycle()}
        currentCoroutineContext().ensureActive()
        val text=extractor.readingOrder(lines)
        _state.update{it.copy(text=text,rows=extractor.extract(lines,ZoneId.systemDefault().id,photo.digest),
            error=if(text.isBlank())"没有识别到文字，请裁剪、旋转或换清晰图片，也可手动添加"else null)}
    }
    fun text(value:String){_state.update{it.copy(text=value.take(20000))}}
    fun reparse(){val s=_state.value;_state.update{it.copy(rows=extractor.extractText(s.text,ZoneId.systemDefault().id,s.photo?.digest))}}
    fun change(index:Int,change:(ImageEventDraft)->ImageEventDraft){_state.update{it.copy(rows=it.rows.mapIndexed{i,row->if(i==index)change(row)else row},confirmDuplicates=false)}}
    fun remove(index:Int){_state.update{it.copy(rows=it.rows.filterIndexed{i,_->i!=index},confirmDuplicates=false)}}
    fun add(){_state.update{it.copy(rows=it.rows+ImageEventDraft(ManualEventDraft(source=if(it.photo==null)SourceKind.MANUAL else SourceKind.IMAGE_IMPORT,imageDigest=it.photo?.digest),emptyList(),false))}}
    fun dismissDuplicates(){_state.update{it.copy(confirmDuplicates=false)}}
    fun save(allowDuplicates:Boolean=false)=job {
        val drafts=_state.value.rows.filter{it.selected}.map{it.draft};require(drafts.isNotEmpty())
        val validated=drafts.map{requireNotNull(EventDraftValidator.validate(it).event)}
        app.awaitReminderReady()
        if(!allowDuplicates){
            val existing=app.database.events().allCanonical().filter{it.state=="ACTIVE"}.map(app.recognition.fusion::snapshot)
            fun signature(e:RecognizedEvent):String {val t=e.task?.deadline?:e.meeting?.scheduledTime;return "${e.title.trim()}|${t?.date}|${t?.time}|${t?.timezone}"}
            val signatures=validated.map(::signature)
            val duplicates=drafts.indices.count{i->existing.any{entity->entity.id!=drafts[i].entityId&&
                (signature(entity.event)==signatures[i]||drafts[i].imageDigest?.let{digest->entity.members.any{it.result.externalIds?.get("imageDigest")==digest}}==true)}||signatures.take(i).contains(signatures[i])}
            if(duplicates>0){_state.update{it.copy(duplicates=duplicates,confirmDuplicates=true)};return@job}
        }
        var ids=emptyList<String>()
        app.mutateEvent{ids=ManualEventService(app.recognition.fusion).save(drafts)}
        _state.update{it.copy(savedIds=ids,text="",rows=emptyList(),photo=null)}
        cleanup()
    }
    private fun cleanup(){owned.forEach(images::remove);owned.clear();images.remove(cameraFile);cameraFile=null}
    override fun onCleared(){disposed=true;if(!_state.value.busy)cleanup();super.onCleared()}
}
