package ai.tasksense.app.recognition

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import ai.tasksense.core.recognition.RecognitionResult
import com.google.gson.*
import com.google.gson.stream.*
import java.security.KeyStore
import java.time.*
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface PayloadProtector {
    fun encrypt(plain:ByteArray):ByteArray
    fun decrypt(ciphertext:ByteArray):ByteArray
}
class KeystorePayloadProtector:PayloadProtector {
    private val alias="tasksense.events.v1"
    @Synchronized private fun key():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(alias,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
    override fun encrypt(plain:ByteArray):ByteArray {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val iv=cipher.iv
        return byteArrayOf(iv.size.toByte())+iv+cipher.doFinal(plain)
    }
    override fun decrypt(ciphertext:ByteArray):ByteArray {
        require(ciphertext.isNotEmpty())
        val length=ciphertext[0].toInt() and 255
        require(length in 12..16 && ciphertext.size>length+1)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,ciphertext.copyOfRange(1,length+1)))
        return cipher.doFinal(ciphertext.copyOfRange(length+1,ciphertext.size))
    }
}
/** Same storage format and key as [inner]; only repeated work is skipped. */
class CachingPayloadProtector(private val inner:PayloadProtector):PayloadProtector {
    private val cache=ai.tasksense.core.CipherCache()
    override fun encrypt(plain:ByteArray)=inner.encrypt(plain).also{cache.remember(it,plain)}
    override fun decrypt(ciphertext:ByteArray)=cache.read(ciphertext,inner::decrypt)
    fun forget()=cache.forget()
}
/** Bytes as Base64 text. Undo history written by earlier versions as a list of numbers still reads the same. */
internal object CompactBytes:TypeAdapter<ByteArray>() {
    override fun write(out:JsonWriter,value:ByteArray?){if(value==null)out.nullValue()else out.value(Base64.getEncoder().encodeToString(value))}
    override fun read(input:JsonReader):ByteArray?=when(input.peek()) {
        JsonToken.NULL->{input.nextNull();null}
        JsonToken.BEGIN_ARRAY->{val bytes=java.io.ByteArrayOutputStream();input.beginArray();while(input.hasNext())bytes.write(input.nextInt());input.endArray();bytes.toByteArray()}
        else->Base64.getDecoder().decode(input.nextString())
    }
}
object ResultCodec {
    private fun <T> adapter(parse:(String)->T,format:(T)->String)=object:JsonSerializer<T>,JsonDeserializer<T>{
        override fun serialize(value:T,type:java.lang.reflect.Type,context:JsonSerializationContext):JsonElement=JsonPrimitive(format(value))
        override fun deserialize(value:JsonElement,type:java.lang.reflect.Type,context:JsonDeserializationContext):T=parse(value.asString)
    }
    val gson:Gson=GsonBuilder()
        .registerTypeAdapter(Instant::class.java,adapter(Instant::parse,Instant::toString))
        .registerTypeAdapter(LocalDate::class.java,adapter(LocalDate::parse,LocalDate::toString))
        .registerTypeAdapter(LocalTime::class.java,adapter(LocalTime::parse,LocalTime::toString))
        .registerTypeAdapter(ByteArray::class.java,CompactBytes)
        .serializeNulls().create()
    fun encode(result:RecognitionResult):ByteArray=gson.toJson(result).toByteArray(Charsets.UTF_8)
    fun decode(bytes:ByteArray):RecognitionResult=gson.fromJson(bytes.toString(Charsets.UTF_8),RecognitionResult::class.java)
}
