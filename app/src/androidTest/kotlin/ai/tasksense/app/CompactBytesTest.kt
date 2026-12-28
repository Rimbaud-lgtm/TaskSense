package ai.tasksense.app

import ai.tasksense.app.recognition.ResultCodec
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CompactBytesTest {
    private data class Holder(val data:ByteArray?)
    @Test fun oldNumberListsAndNewTextBothRead() {
        val bytes=byteArrayOf(0,1,-1,127,-128)
        assertArrayEquals(bytes,ResultCodec.gson.fromJson("{\"data\":[0,1,-1,127,-128]}",Holder::class.java).data)
        val text=ResultCodec.gson.toJson(Holder(bytes));assertFalse(text.contains("["))
        assertArrayEquals(bytes,ResultCodec.gson.fromJson(text,Holder::class.java).data)
        assertNull(ResultCodec.gson.fromJson(ResultCodec.gson.toJson(Holder(null)),Holder::class.java).data)
    }
}
