package ai.tasksense.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tasksense.app.recognition.OnnxFollowUpReader
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** The phone must read a pair the way the computer did when the model was measured. Invented sentences only. */
@RunWith(AndroidJUnit4::class) class FollowUpReaderTest {
    @Test fun phoneAgreesWithTheComputer() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val rows=instrumentation.context.assets.open("everyday/followup-scores.tsv").bufferedReader().readLines().filter{it.isNotBlank()}
        val times=mutableListOf<Long>()
        OnnxFollowUpReader(instrumentation.targetContext).use{reader->
            rows.forEach{row->
                val part=row.split('\t');val want=part.drop(2).map{it.toFloat()}
                val got=requireNotNull(reader.read(part[0],part[1])){"no answer"};times+=reader.lastMillis
                val list=listOf(got.talk,got.move,got.cancel,got.other)
                assertEquals(part[1],want.indexOf(want.max()),list.indexOf(list.max()))
                list.zip(want).forEach{(a,b)->assertEquals(part[1],b,a,.08f)}
            }
        }
        Log.i("FollowUp","pairs=${rows.size} median=${times.sorted()[times.size/2]}ms max=${times.max()}ms")
    }
}
