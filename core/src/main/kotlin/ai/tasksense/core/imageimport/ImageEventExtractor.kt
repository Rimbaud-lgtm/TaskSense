package ai.tasksense.core.imageimport

import ai.tasksense.core.SourceKind
import ai.tasksense.core.manual.*
import java.time.LocalDate

data class OcrLine(val text:String,val left:Int=0,val top:Int=0,val right:Int=0,val bottom:Int=0)
data class ImageEventDraft(val draft:ManualEventDraft,val warnings:List<String>,val selected:Boolean=false)

/** Image import has no trusted sent-at anchor. Never resolve missing years, weekdays or relative dates to now. */
class ImageEventExtractor {
    private val fullDate=Regex("(?<!\\d)(20\\d{2})[年./-]\\s*(\\d{1,2})[月./-]\\s*(\\d{1,2})日?")
    private val clock=Regex("(?<!\\d)([01]?\\d|2[0-3])[:：]([0-5]\\d)(?!\\d)")
    private val chineseClock=Regex("(上午|下午|晚上|中午|早上)?\\s*([01]?\\d|2[0-3])[点时](?:([0-5]?\\d)分?|半)?")
    private val transport=Regex("(?<![A-Z0-9])(?:[GDKTZC]\\d{1,5}|[A-Z0-9]{2}\\s?\\d{3,4})(?![A-Z0-9])")
    private val location=Regex("(?:会议地点|上课地点|地点|地址|教室)[：:]\\s*([^\\n;；]+)")
    private fun field(text:String,key:String)=Regex("(?:$key)[：:]\\s*([^\\n;；]+)").find(text)?.groupValues?.get(1)?.trim().orEmpty()
    fun extract(lines:List<OcrLine>,timezone:String,imageDigest:String?=null):List<ImageEventDraft> {
        val headers=lines.filter{Regex("^(周|星期)[一二三四五六日天]$").matches(it.text.trim())}
        if(headers.size>=2&&lines.any{it.text.contains("课表")||it.text.contains("课程表")}) {
            val top=headers.maxOf{it.bottom}
            val cells=lines.filter{it.top>=top&&it.text.trim().length>1&&
                !clock.containsMatchIn(it.text)&&!Regex("^(第?[0-9一二三四五六七八九十]+节|星期|周次|时间|节次)").containsMatchIn(it.text)&&
                it.left>=headers.minOf{h->h.left}-20}
            return cells.take(100).map{line->
                val weekday=headers.minByOrNull{kotlin.math.abs((it.left+it.right)-(line.left+line.right))}?.text.orEmpty()
                val candidate=parse(line.text,timezone,imageDigest)
                candidate.copy(draft=candidate.draft.copy(category=ManualCategory.MEETING,date="",time=""),
                    warnings=(candidate.warnings+"课程表单元格：$weekday；请填写实际上课日期和时刻，多行单元格可合并校对").distinct())
            }.ifEmpty{extractText(readingOrder(lines),timezone,imageDigest)}
        }
        return extractText(readingOrder(lines),timezone,imageDigest)
    }
    /** Join aligned line boxes into rows; preserve newlines between rows so table entries remain separate. */
    fun readingOrder(lines:List<OcrLine>):String {
        val rows=mutableListOf<MutableList<OcrLine>>()
        lines.take(2000).sortedBy{it.top}.forEach{line->
            val row=rows.lastOrNull()
            if(row!=null&&line.bottom>line.top&&kotlin.math.abs(row.first().top-line.top)<maxOf(4,(line.bottom-line.top)/2))row+=line
            else rows+=mutableListOf(line)
        }
        return rows.joinToString("\n"){it.sortedBy{l->l.left}.joinToString("  "){l->l.text}}.take(20000)
    }
    fun extractText(input:String,timezone:String,imageDigest:String?=null):List<ImageEventDraft> {
        val text=input.take(20000).replace('／','/').replace('－','-')
        val nonempty=text.lines().map{it.trim()}.filter{it.isNotBlank()}
        if(nonempty.isEmpty())return emptyList()
        val chunks=mutableListOf<String>();val current=mutableListOf<String>()
        nonempty.forEach{line->
            // Full dates start a new item once the previous item already has a date and a time.
            // Explicit arrival/end labels belong to the same itinerary.
            val newDate=fullDate.containsMatchIn(line)&&current.any{fullDate.containsMatchIn(it)}&&
                current.any{clock.containsMatchIn(it)||chineseClock.containsMatchIn(it)}&&
                !Regex("^(结束|抵达|到达|返程时间)").containsMatchIn(line)
            val newHeading=Regex("^(日程|事项|课程|会议|车票|航班|行程)\\s*[一二三四五六七八九十0-9]+[：:、. ]").containsMatchIn(line)
            if((newDate||newHeading)&&current.isNotEmpty()){chunks+=current.joinToString("\n");current.clear()}
            current+=line
        }
        if(current.isNotEmpty())chunks+=current.joinToString("\n")
        return chunks.take(100).map{chunk->parse(chunk,timezone,imageDigest)}
    }
    private fun parse(text:String,zone:String,digest:String?):ImageEventDraft {
        val warnings=mutableListOf("图片识别须逐项校对后勾选保存")
        val dates=fullDate.findAll(text).mapNotNull{m->runCatching{LocalDate.of(m.groupValues[1].toInt(),m.groupValues[2].toInt(),m.groupValues[3].toInt())}.getOrNull()}.toList()
        var date=dates.firstOrNull()?.toString().orEmpty()
        val times=clock.findAll(text).map{m->"%02d:%s".format(m.groupValues[1].toInt(),m.groupValues[2])}.toList().ifEmpty{
            chineseClock.findAll(text).mapNotNull{m->
                var hour=m.groupValues[2].toInt();val period=m.groupValues[1]
                if(period.isEmpty()&&hour in 1..11){warnings += "中文时刻缺少上下午，请补充";null}else{
                    if(period in setOf("下午","晚上")&&hour in 1..11)hour+=12
                    val minute=if(m.value.endsWith("半"))30 else m.groupValues[3].toIntOrNull()?:0
                    "%02d:%02d".format(hour,minute)
                }
            }.toList()
        }
        if(date.isEmpty())warnings += "缺少完整年月日；相对时间和星期不能按导入日推算"
        if(Regex("待定|另行通知|取消|暂缓|改期").containsMatchIn(text))warnings += "可能含待定、取消或变更，请核对是否需要创建"
        val number=transport.find(text.uppercase())?.value?.replace(" ","").orEmpty()
        val category=when{
            number.isNotEmpty()||Regex("火车票|机票|行程单|出发|航班|登机").containsMatchIn(text)->ManualCategory.TRIP
            Regex("提交|缴交|材料截止").containsMatchIn(text)->ManualCategory.TASK
            Regex("会议|组会|开题|讲座|课程|课表|答辩|考试").containsMatchIn(text)->ManualCategory.MEETING
            else->ManualCategory.PERSONAL_EVENT
        }
        if(Regex("周[一二三四五六日天]|星期[一二三四五六日天]|第.+节").containsMatchIn(text)&&date.isEmpty())
            warnings += "课程表需补全上课日期；矩阵课表请用裁剪分区或新增候选逐节校对"
        val explicitTitle=field(text,"标题|主题|课程名称|会议名称|事项")
        val title=explicitTitle.ifBlank{text.lines().firstOrNull{line->line.isNotBlank()&&!Regex("^(日期|时间|地点|材料|备注|地址)[：:]").containsMatchIn(line)}.orEmpty()}.take(120)
        var start=times.firstOrNull().orEmpty();var end="";var endDate=""
        if(times.size==2&&Regex("[-–—~～至]|结束|抵达|到达").containsMatchIn(text)) {
            end=times[1];endDate=dates.getOrNull(1)?.toString()?:date
            if(dates.size<2&&end<start){end="";endDate="";warnings += "结束早于开始，跨日日期需人工补齐"}
        }else if(times.size>1){start="";warnings += "出现多个时刻，开始与结束的归属需人工确认"}
        if(date.isEmpty())start=""
        // International itineraries require explicit source timezones, never assume the phone zone is both endpoints.
        if(category==ManualCategory.TRIP&&Regex("国际|时差|当地时间|UTC|GMT").containsMatchIn(text)){
            date=dates.firstOrNull()?.toString().orEmpty();start="";end="";endDate="";warnings += "跨时区行程请明确出发与抵达时区及时间"
        }
        return ImageEventDraft(ManualEventDraft(source=SourceKind.IMAGE_IMPORT,category=category,title=title,date=date,time=start,
            endDate=endDate,endTime=end,timezone=zone,endTimezone=zone,location=location.find(text)?.groupValues?.get(1)?.trim().orEmpty(),
            requirements=field(text,"要求|任务要求"),materials=field(text,"材料|需携带|携带"),notes=field(text,"备注"),
            departure=field(text,"出发地|始发站|出发站"),destination=field(text,"目的地|终到站|到达站"),
            transportNumber=number,seatOrTerminal=field(text,"座位|座席|航站楼"),imageDigest=digest),warnings.distinct())
    }
}
