package ai.tasksense.core.quick

import ai.tasksense.core.manual.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class QuickAddTest {
    /** Thursday 2026-12-24, 13:25. */
    private val now=LocalDateTime.of(2026,12,24,13,25).atZone(ZoneId.of("Asia/Shanghai"))
    private fun read(text:String)=QuickAdd.parse(text,now)!!
    private fun check(text:String,title:String,date:String?,time:String?,end:String?=null,place:String?=null,bring:String?=null,category:ManualCategory?=null) {
        val e=read(text);assertEquals(text,listOf(title,date,time,end,place,bring),listOf(e.title,e.date?.toString(),e.time?.toString(),e.endTime?.toString(),e.place,e.bring))
        if(category!=null)assertEquals(text,category,e.category)
    }
    @Test fun designExample()=check("明天下午三点去教务处交申请表，带身份证","交申请表","2026-12-25","15:00",null,"教务处","身份证",ManualCategory.TASK)
    @Test fun dates() {
        check("1月3号交论文初稿","交论文初稿","2027-01-03",null);check("12月30日下午两点半答辩","答辩","2026-12-30","14:30",category=ManualCategory.MEETING)
        check("3天后交作业","交作业","2026-12-27",null);check("25号晚上8点聚餐","聚餐","2026-12-25","20:00");check("5号买票","买票","2027-01-05",null)
        check("月底前交报告","交报告","2026-12-31",null,category=ManualCategory.TASK);check("下周三上午十点组会","组会","2026-12-30","10:00",category=ManualCategory.MEETING)
        check("周四早上9点上课","上课","2026-12-31","09:00");check("周四下午4点取快递","取快递","2026-12-24","16:00");check("周末去超市买菜","买菜","2026-12-26",null,place="超市")
        check("两周后体检","体检","2027-01-07",null);check("2027-01-08 14:00 开题报告","开题报告","2027-01-08","14:00");check("1/8 复诊","复诊","2027-01-08",null)
    }
    @Test fun clocks() {
        check("今晚八点半看电影","看电影","2026-12-24","20:30");check("明早7点跑步","跑步","2026-12-25","07:00");check("3点开会","开会","2026-12-24","15:00")
        check("9点给妈妈打电话","给妈妈打电话","2026-12-24","21:00");check("中午和导师吃饭","和导师吃饭","2026-12-25","12:00");check("明天中午12点吃饭","吃饭","2026-12-25","12:00")
        check("晚上11点一刻提交","提交","2026-12-24","23:15");check("明天15:20 高铁站接人","接人","2026-12-25","15:20",place="高铁站");check("下午交表","交表",null,null)
        check("20分钟后关火","关火","2026-12-24","13:45");check("一个半小时后开会","开会","2026-12-24","14:55");check("半小时后取外卖","取外卖","2026-12-24","13:55")
    }
    @Test fun ranges() {
        check("明天下午3点到5点在理科楼302开组会","开组会","2026-12-25","15:00","17:00","理科楼302");check("明天8:00-9:35 机器学习，教二105","机器学习","2026-12-25","08:00","09:35","教二105")
        check("后天上午10点讨论方案，大概两个小时","讨论方案","2026-12-26","10:00","12:00");check("明天上午11点到1点面试","面试","2026-12-25","11:00","13:00")
    }
    @Test fun plainTaskHasNoInventedTime() {check("买打印纸","买打印纸",null,null,category=ManualCategory.TASK);check("提醒我记得回复合作方邮件","回复合作方邮件",null,null);assertNull(QuickAdd.parse("  ",now))}
    @Test fun wordsThatOnlyLookLikeTimes() {check("明天有课","课","2026-12-25",null);check("有点累，去5号楼取资料","有点累，取资料",null,null,place="5号楼");check("一点都不想做的实验报告明天交","一点都不想做的实验报告，交","2026-12-25",null)}
    @Test fun everyReadingCanBeSaved() {listOf("明天下午3点到5点在理科楼302开组会","买打印纸","月底前交报告").forEach{assertTrue(it,EventDraftValidator.validate(read(it).draft(now.zone,15),now.toInstant()).valid)}}
    @Test fun studentWaysOfSayingIt() {
        check("明天早八在教三201上课","上课","2026-12-25","08:00",place="教三201");check("元旦前把论文初稿写完","把论文初稿写完","2027-01-01",null)
        check("今晚12点提交","提交","2026-12-25","00:00");check("周六六点万达吃火锅","吃火锅","2026-12-26","18:00",place="万达")
    }
}
