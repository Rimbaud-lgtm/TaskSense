package ai.tasksense.core

/**
 * Remembers what a ciphertext decrypts to, in memory only. Hardware keys take several milliseconds per call and the same
 * unchanged rows are read many times per action. Lookups compare the whole ciphertext, so a changed row never hits.
 */
class CipherCache(private val maxBytes:Int=4*1024*1024) {
    private class Key(val bytes:ByteArray){private val hash=bytes.contentHashCode()
        override fun hashCode()=hash
        override fun equals(other:Any?)=other is Key&&bytes.contentEquals(other.bytes)}
    private val entries=LinkedHashMap<Key,ByteArray>(64,.75f,true)
    private var held=0;private var generation=0
    val size:Int @Synchronized get()=entries.size
    fun read(ciphertext:ByteArray,decrypt:(ByteArray)->ByteArray):ByteArray {
        val key=Key(ciphertext.copyOf());val started:Int
        synchronized(this){entries[key]?.let{return it.copyOf()};started=generation}
        val plain=decrypt(ciphertext);put(key,plain.copyOf(),started);return plain
    }
    fun remember(ciphertext:ByteArray,plain:ByteArray)=put(Key(ciphertext.copyOf()),plain.copyOf(),synchronized(this){generation})
    @Synchronized private fun put(key:Key,plain:ByteArray,started:Int) {
        // A read that began before forget() must not bring erased content back.
        if(started!=generation||key.bytes.size+plain.size>maxBytes)return
        entries.put(key,plain)?.let{held-=key.bytes.size+it.size}
        held+=key.bytes.size+plain.size
        val oldest=entries.entries.iterator()
        while(held>maxBytes&&oldest.hasNext()){val entry=oldest.next();held-=entry.key.bytes.size+entry.value.size;entry.value.fill(0);oldest.remove()}
    }
    @Synchronized fun forget(){entries.values.forEach{it.fill(0)};entries.clear();held=0;generation++}
}
