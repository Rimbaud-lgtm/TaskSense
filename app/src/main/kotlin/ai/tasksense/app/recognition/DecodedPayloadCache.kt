package ai.tasksense.app.recognition

/** Structured local results only; discard entries as soon as their encrypted rows disappear. */
internal class DecodedPayloadCache<T>(private val decode:(ByteArray)->T) {
    private data class Entry<T>(val cipher:ByteArray,val value:T)
    private val entries=mutableMapOf<String,Entry<T>>()
    fun retain(ids:Set<String>){entries.keys.retainAll(ids)}
    fun read(id:String,cipher:ByteArray):T {
        entries[id]?.takeIf{it.cipher.contentEquals(cipher)}?.let{return it.value}
        entries.remove(id)
        return decode(cipher).also{entries[id]=Entry(cipher.copyOf(),it)}
    }
}
