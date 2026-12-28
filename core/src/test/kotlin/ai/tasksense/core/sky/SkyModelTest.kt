package ai.tasksense.core.sky

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class SkyModelTest {
    private fun lab(color:Int):DoubleArray {
        fun lin(shift:Int):Double{val v=((color shr shift) and 0xFF)/255.0;return if(v<=.04045)v/12.92 else ((v+.055)/1.055).pow(2.4)}
        val r=lin(16);val g=lin(8);val b=lin(0)
        fun f(t:Double)=if(t>.008856)cbrt(t)else 7.787*t+16.0/116
        val x=f((.4124*r+.3576*g+.1805*b)/.95047);val y=f(.2126*r+.7152*g+.0722*b);val z=f((.0193*r+.1192*g+.9505*b)/1.08883)
        return doubleArrayOf(116*y-16,500*(x-y),200*(y-z))
    }
    private fun distance(a:Int,b:Int):Double{val p=lab(a);val q=lab(b);return sqrt((0..2).sumOf{(p[it]-q[it]).pow(2)})}
    private val spots=listOf(40.0 to 60.0,200.0 to 200.0,350.0 to 420.0,60.0 to 620.0,300.0 to 800.0)
    /** The old palette jumped by more than 70 at 5:30 and 19:00. Nothing may jump again. */
    @Test fun skyNeverJumpsInsideAnyMinuteOfTheDay() {
        for(m in 0 until 1440){
            val a=SkyModel.frame(m);val b=SkyModel.frame(m+1)
            spots.forEach{(x,y)->val d=distance(SkyModel.colorAt(a,x,y),SkyModel.colorAt(b,x,y));assertTrue("minute $m moved $d",d<3.0)}
        }
    }
    @Test fun surfacesFadeInsteadOfFlipping() {
        for(m in 0 until 1440){
            assertTrue(abs(SkyModel.night(m)-SkyModel.night(m+1))<.03)
            val a=SkyModel.palette(m).cardFill ushr 24;val b=SkyModel.palette(m+1).cardFill ushr 24
            assertTrue("card alpha at $m",abs(a-b)<=4)
        }
        assertEquals(0.0,SkyModel.night(720),0.0);assertEquals(1.0,SkyModel.night(0),0.0)
    }
    @Test fun textFlipsOnlyOnceAtDawnAndOnceAtDusk() {
        listOf<(SkyModel.Palette)->SkyModel.Ink>({it.bare},{it.card},{it.pill},{it.bar},{it.active}).forEach{pick->
            val flips=(0 until 1440).filter{pick(SkyModel.palette(it)).light!=pick(SkyModel.palette(it+1)).light}
            assertEquals("$flips",2,flips.size)
            assertTrue(flips[0] in 285..395);assertTrue(flips[1] in 1100..1230)
        }
    }
    @Test fun mainTextStaysReadableAllDay() {
        for(m in 0 until 1440){
            val frame=SkyModel.frame(m);val p=SkyModel.palette(m)
            listOf(24.0 to 45.0,110.0 to 80.0,24.0 to 320.0,60.0 to 600.0).forEach{(x,y)->
                val c=SkyModel.contrast(p.bare.text and 0xFFFFFF,SkyModel.colorAt(frame,x,y))
                assertTrue("minute $m contrast $c",c>=4.0)}
        }
    }
}
