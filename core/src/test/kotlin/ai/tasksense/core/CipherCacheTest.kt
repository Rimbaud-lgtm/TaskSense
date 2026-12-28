package ai.tasksense.core

import org.junit.Assert.*
import org.junit.Test

class CipherCacheTest {
    private var calls=0
    private fun open(bytes:ByteArray):ByteArray{calls++;return bytes.reversedArray()}
    @Test fun unchangedCiphertextIsOpenedOnce() {
        val cache=CipherCache();val row=byteArrayOf(1,2,3)
        repeat(5){assertTrue(cache.read(row.copyOf(),::open).contentEquals(byteArrayOf(3,2,1)))};assertEquals(1,calls)
        cache.read(byteArrayOf(1,2,4),::open);assertEquals(2,calls)
    }
    @Test fun callersCannotDamageWhatIsStored() {
        val cache=CipherCache();val row=byteArrayOf(1,2,3)
        cache.read(row,::open).fill(9);cache.read(row,::open).fill(9)
        assertTrue(cache.read(row,::open).contentEquals(byteArrayOf(3,2,1)))
    }
    @Test fun forgetErasesEvenAReadThatWasStillRunning() {
        val cache=CipherCache();cache.remember(byteArrayOf(1),byteArrayOf(2));cache.forget();assertEquals(0,cache.size)
        cache.read(byteArrayOf(5)){cache.forget();it};assertEquals(0,cache.size)
    }
    @Test fun memoryStaysBoundedAndOldestLeavesFirst() {
        val cache=CipherCache(40)
        for(i in 1..4)cache.remember(ByteArray(5){i.toByte()},ByteArray(5){i.toByte()})
        cache.read(ByteArray(5){1},::open);assertEquals(0,calls)
        cache.remember(ByteArray(5){9},ByteArray(5));assertEquals(4,cache.size)
        cache.read(ByteArray(5){1},::open);assertEquals(0,calls);cache.read(ByteArray(5){2},::open);assertEquals(1,calls)
    }
    @Test fun failedDecryptionIsNotStored() {
        val cache=CipherCache();runCatching{cache.read(byteArrayOf(1)){error("bad")}};assertEquals(0,cache.size)
    }
}
