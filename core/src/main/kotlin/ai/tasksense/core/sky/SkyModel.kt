package ai.tasksense.core.sky

import kotlin.math.*

/**
 * 天光: the app background follows the time of day. Pure numbers only, so every minute can be unit tested.
 * Coordinates are on a 390 x 844 canvas; colours are 0xRRGGBB, palette colours 0xAARRGGBB.
 * There is no switch between a light and a dark theme: everything slides, and each surface picks dark or
 * light text from the brightness that is really behind it.
 */
object SkyModel {
    const val WIDTH=390.0
    const val HEIGHT=844.0
    data class Blob(val color:Int,val alpha:Double,val x:Double,val y:Double,val rx:Double,val ry:Double)
    data class Frame(val top:Int,val middle:Int,val bottom:Int,val blobs:List<Blob>)
    /** [light] is true when the text itself is light (dark background). */
    data class Ink(val light:Boolean,val text:Int,val soft:Int,val now:Int,val warn:Int,val link:Int)
    data class Palette(val night:Double,val bare:Ink,val card:Ink,val pill:Ink,val bar:Ink,val active:Ink,
        val cardFill:Int,val pillFill:Int,val glassFill:Int,val activeFill:Int,val edge:Int,val next:Int)
    private class Key(val minute:Int,val top:Int,val middle:Int,val bottom:Int,vararg val blobs:Blob)
    private val keys=listOf(
        Key(0,0x080D1C,0x0E1730,0x16203F,Blob(0x1E3A6E,0.55,330.0,80.0,300.0,260.0),Blob(0x2B2A5E,0.5,40.0,420.0,280.0,300.0),Blob(0x1A3350,0.5,380.0,640.0,260.0,260.0),Blob(0x2A2550,0.45,90.0,840.0,320.0,220.0)),
        Key(150,0x070C1A,0x0D162D,0x151F3D,Blob(0x1B3563,0.5,330.0,80.0,300.0,260.0),Blob(0x28285A,0.5,40.0,420.0,280.0,300.0),Blob(0x1A3350,0.5,380.0,640.0,260.0,260.0),Blob(0x2A2550,0.45,90.0,840.0,320.0,220.0)),
        Key(240,0x0C1530,0x1A2A52,0x2F3E6E,Blob(0x2C4F8E,0.55,320.0,90.0,300.0,260.0),Blob(0x40408A,0.5,40.0,420.0,280.0,300.0),Blob(0x2B5A7A,0.55,380.0,660.0,260.0,260.0),Blob(0x6A5890,0.6,110.0,850.0,340.0,230.0)),
        Key(290,0x22305F,0x3F4A80,0x5F5A8C,Blob(0x3E62A2,0.5,280.0,90.0,300.0,265.0),Blob(0x565198,0.45,40.0,390.0,280.0,300.0),Blob(0x4A7390,0.4,378.0,580.0,265.0,265.0),Blob(0x9A6E92,0.55,100.0,830.0,335.0,240.0)),
        Key(322,0x5E6CA0,0x7373A6,0x8F7699,Blob(0x6C82BC,0.45,190.0,85.0,300.0,268.0),Blob(0x8478B4,0.4,200.0,370.0,275.0,290.0),Blob(0x8A7FA6,0.4,230.0,640.0,300.0,265.0),Blob(0xBC8494,0.5,220.0,835.0,300.0,232.0)),
        Key(352,0x93A2D0,0xA99FC8,0xC8A3B0,Blob(0x93A6DA,0.55,110.0,82.0,300.0,270.0),Blob(0xB79BCB,0.5,300.0,345.0,272.0,284.0),Blob(0xD39AA4,0.6,140.0,710.0,318.0,262.0),Blob(0xE2AE98,0.6,300.0,838.0,278.0,226.0)),
        Key(384,0xB9C9EE,0xDAD1EA,0xF2CFC9,Blob(0xA9BDF0,0.75,55.0,80.0,300.0,270.0),Blob(0xDDBEE8,0.7,360.0,325.0,270.0,280.0),Blob(0xF9BDB0,0.82,80.0,765.0,328.0,260.0),Blob(0xFAD6A8,0.8,345.0,840.0,262.0,221.0)),
        Key(450,0xBBD8F7,0xE6ECF6,0xFFE6CF,Blob(0xA3CBF8,0.85,40.0,80.0,300.0,270.0),Blob(0xD9D0F4,0.7,370.0,320.0,270.0,280.0),Blob(0xFFD0B0,0.85,70.0,770.0,330.0,260.0),Blob(0xFFEDB8,0.9,350.0,820.0,260.0,220.0)),
        Key(720,0xA9D3FA,0xDDEEFB,0xF3F8F4,Blob(0x8CC4FB,0.85,40.0,90.0,300.0,280.0),Blob(0xC2E4F7,0.8,370.0,330.0,270.0,280.0),Blob(0xBDEBDD,0.8,60.0,790.0,320.0,260.0),Blob(0xFFF6CF,0.9,330.0,40.0,230.0,190.0)),
        Key(840,0xA9D0F8,0xE0ECF8,0xF8F1E6,Blob(0x93C3F8,0.85,40.0,90.0,300.0,280.0),Blob(0xCFD3F6,0.75,370.0,340.0,270.0,280.0),Blob(0xFFDDB8,0.8,60.0,790.0,320.0,260.0),Blob(0xDDF0DC,0.75,362.0,430.0,235.0,205.0)),
        Key(930,0xAACDF5,0xE5E8F5,0xFCE6CF,Blob(0x99C2F5,0.9,40.0,90.0,300.0,280.0),Blob(0xCDBFF2,0.75,370.0,340.0,270.0,280.0),Blob(0xFFC9A2,0.88,60.0,780.0,330.0,260.0),Blob(0xA9DDE4,0.7,380.0,810.0,240.0,220.0)),
        Key(1050,0xC5CCF0,0xF6DCD8,0xFFCFA0,Blob(0xB0BEF0,0.85,40.0,80.0,300.0,270.0),Blob(0xF0B6CB,0.75,370.0,350.0,280.0,290.0),Blob(0xFFB27C,0.9,70.0,770.0,340.0,270.0),Blob(0xFFD79A,0.85,350.0,830.0,270.0,230.0)),
        Key(1105,0xC6BCE6,0xF2C6CA,0xFBB48C,Blob(0xB5ABE4,0.82,40.0,80.0,300.0,270.0),Blob(0xEDA0BA,0.72,368.0,350.0,280.0,290.0),Blob(0xFB9E70,0.82,70.0,772.0,340.0,270.0),Blob(0xFCC088,0.8,345.0,832.0,270.0,230.0)),
        Key(1132,0xA29ACB,0xC39CB6,0xD69383,Blob(0x9A95CE,0.65,85.0,80.0,300.0,268.0),Blob(0xC088AA,0.6,300.0,362.0,280.0,292.0),Blob(0xD98A74,0.65,120.0,765.0,336.0,266.0),Blob(0xDDA07E,0.6,290.0,838.0,285.0,228.0)),
        Key(1158,0x7270AA,0x8A719C,0xA3707F,Blob(0x7274B2,0.5,170.0,80.0,300.0,265.0),Blob(0x8D6C9E,0.45,200.0,375.0,280.0,295.0),Blob(0xA86B7C,0.5,220.0,730.0,310.0,264.0),Blob(0xB27A80,0.5,210.0,844.0,300.0,226.0)),
        Key(1186,0x40467F,0x57508A,0x724F7C,Blob(0x4B599A,0.5,255.0,80.0,300.0,262.0),Blob(0x604C8A,0.45,110.0,395.0,280.0,298.0),Blob(0x7A4F7C,0.45,310.0,690.0,280.0,262.0),Blob(0x94606F,0.55,130.0,852.0,322.0,223.0)),
        Key(1230,0x101A3C,0x22305C,0x3E3B6C,Blob(0x2A4482,0.6,330.0,80.0,300.0,260.0),Blob(0x403A7C,0.55,40.0,420.0,280.0,300.0),Blob(0x2E4F78,0.5,380.0,640.0,260.0,260.0),Blob(0x7E5270,0.6,80.0,860.0,340.0,220.0)),
        Key(1380,0x090F20,0x111B38,0x1B2549,Blob(0x20407A,0.55,330.0,80.0,300.0,260.0),Blob(0x2E2C64,0.5,40.0,420.0,280.0,300.0),Blob(0x1C3856,0.5,380.0,640.0,260.0,260.0),Blob(0x34295A,0.5,90.0,850.0,320.0,220.0)),
        Key(1440,0x080D1C,0x0E1730,0x16203F,Blob(0x1E3A6E,0.55,330.0,80.0,300.0,260.0),Blob(0x2B2A5E,0.5,40.0,420.0,280.0,300.0),Blob(0x1A3350,0.5,380.0,640.0,260.0,260.0),Blob(0x2A2550,0.45,90.0,840.0,320.0,220.0)),
    )
    private fun part(color:Int,shift:Int)=(color shr shift) and 0xFF
    private fun mix(a:Int,b:Int,t:Double):Int {
        fun one(shift:Int)=(part(a,shift)+(part(b,shift)-part(a,shift))*t).roundToInt().coerceIn(0,255) shl shift
        return one(16) or one(8) or one(0)
    }
    private fun lerp(a:Double,b:Double,t:Double)=a+(b-a)*t
    fun frame(minuteOfDay:Int):Frame {
        val m=Math.floorMod(minuteOfDay,1440)
        val index=keys.indexOfLast{it.minute<=m}.coerceAtMost(keys.size-2)
        val a=keys[index];val b=keys[index+1];val t=(m-a.minute).toDouble()/(b.minute-a.minute)
        return Frame(mix(a.top,b.top,t),mix(a.middle,b.middle,t),mix(a.bottom,b.bottom,t),a.blobs.zip(b.blobs){p,q->
            Blob(mix(p.color,q.color,t),lerp(p.alpha,q.alpha,t),lerp(p.x,q.x,t),lerp(p.y,q.y,t),lerp(p.rx,q.rx,t),lerp(p.ry,q.ry,t))})
    }
    /** 0 in daylight, 1 at night, sliding through dawn (4:45-6:35) and dusk (18:20-20:30). */
    fun night(minuteOfDay:Int):Double {
        val m=Math.floorMod(minuteOfDay,1440)
        fun ease(raw:Double):Double{val x=raw.coerceIn(0.0,1.0);return x*x*(3-2*x)}
        return if(m<720)1-ease((m-285)/110.0) else ease((m-1100)/130.0)
    }
    /** Colour of the sky at one spot of the canvas. */
    fun colorAt(frame:Frame,x:Double,y:Double):Int {
        val t=(y/HEIGHT).coerceIn(0.0,1.0)
        val base=if(t<.5)mix(frame.top,frame.middle,t*2)else mix(frame.middle,frame.bottom,(t-.5)*2)
        return frame.blobs.fold(base){color,blob->
            val r=hypot((x-blob.x)/blob.rx,(y-blob.y)/blob.ry)
            if(r<1)mix(color,blob.color,blob.alpha*(1-r))else color
        }
    }
    fun luminance(color:Int):Double {
        fun f(shift:Int):Double{val v=part(color,shift)/255.0;return if(v<=.03928)v/12.92 else ((v+.055)/1.055).pow(2.4)}
        return .2126*f(16)+.7152*f(8)+.0722*f(0)
    }
    fun contrast(a:Int,b:Int):Double{val x=luminance(a)+.05;val y=luminance(b)+.05;return if(x>y)x/y else y/x}
    private const val WHITE=0xFFFFFF
    private const val BLACK=0x080C14
    private fun opaque(color:Int)=color or (0xFF shl 24)
    private fun argb(color:Int,alpha:Double)=(color and 0xFFFFFF) or ((alpha*255).roundToInt().coerceIn(0,255) shl 24)
    private fun ink(spots:List<Int>):Ink {
        fun worst(color:Int)=spots.minOf{contrast(color,it)}
        val light=worst(WHITE)>worst(BLACK);val pure=if(light)WHITE else BLACK
        // Near mid brightness tinted text would be too weak, so it leans towards pure dark or light.
        val near=((12.5-worst(pure))/6).coerceIn(0.0,1.0)
        fun pick(dark:Int,bright:Int)=opaque(mix(if(light)bright else dark,pure,near))
        return Ink(light,pick(0x161B24,0xF5F7FC),pick(0x36404F,0xD3DBE9),pick(0x8F1D04,0xFFB8A4),
            pick(0x7F3703,0xFFC795),pick(0x1A4FB4,0xB9D4FF))
    }
    private fun spots(vararg xy:Pair<Int,Int>)=xy.toList()
    private val bareSpots=spots(24 to 45,110 to 80,200 to 80,24 to 205,60 to 230,200 to 230,24 to 320,60 to 420,24 to 520,60 to 600)
    private val cardSpots=spots(90 to 270,340 to 330,90 to 430,340 to 480,200 to 560)
    private val pillSpots=spots(40 to 152,340 to 152)
    private val barSpots=spots(60 to 795,200 to 795,350 to 795)
    fun palette(minuteOfDay:Int):Palette {
        val frame=frame(minuteOfDay);val night=night(minuteOfDay)
        fun go(day:Double,dark:Double)=lerp(day,dark,night)
        fun behind(list:List<Pair<Int,Int>>)=list.map{(x,y)->colorAt(frame,x.toDouble(),y.toDouble())}
        val card=go(.74,.13);val pill=go(.5,.13);val glass=mix(WHITE,0x0C142A,night);val glassAlpha=go(.52,.5);val active=go(.78,.22)
        val low=behind(barSpots).map{mix(it,glass,glassAlpha)}
        return Palette(night,ink(behind(bareSpots)),ink(behind(cardSpots).map{mix(it,WHITE,card)}),
            ink(behind(pillSpots).map{mix(it,WHITE,pill)}),ink(low),ink(low.take(1).map{mix(it,WHITE,active)}),
            argb(WHITE,card),argb(WHITE,pill),argb(glass,glassAlpha),argb(WHITE,active),argb(WHITE,go(.75,.28)),
            opaque(mix(0x1F5FD9,0x2F62C9,night)))
    }
}
