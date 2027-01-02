package com.sr71.diagnostics

import java.io.*
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Optional diagnostics prefix to a board-labelled live frame. One instance per direct login. */
class SourceWire(pin: String, challenge: ByteArray) {
    private val key = run {
        require(challenge.size == 16)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(pin.toByteArray(Charsets.US_ASCII), "HmacSHA256"))
        mac.update("SR71/phone/preview/v1".toByteArray(Charsets.US_ASCII))
        SecretKeySpec(mac.doFinal(challenge), "AES")
    }
    private var sequence = 0L

    data class View(val people:Int = -1, val age:Int = 0, val image:ByteArray = byteArrayOf()) {
        init { require(people in -1..255 && age in 0..3000 && image.size<=MAX_IMAGE) }
        fun json() = "[" + people + "," + age + ",\"" + Base64.getEncoder().encodeToString(image) + "\"]"
    }
    data class Drive(val direction:Int,val radar:Int,val front:Int,val rear:Int,
                     val turn:Int,val subscribed:Int,val frontState:Int,val rearState:Int) {
        val fields=listOf(direction,radar,front,rear,turn,subscribed,frontState,rearState)
        init {
            require(direction in 0..4 && radar in 0..3 && front in 0..3 && rear in 0..3)
            require(turn in 0..2 && subscribed in 0..1 && frontState in 0..4 && rearState in 0..4)
        }
    }
    data class State(val peopleOn:Boolean, val ai:Int, val radarAlarm:Int, val cameraAlarm:Int,
        val allowed:Boolean, val front:View, val rear:View, val drive:Drive?=null) {
        init {
            require(ai in 0..3 && radarAlarm in 0..15 && cameraAlarm in 0..3)
            require(allowed || (front.image.isEmpty() && rear.image.isEmpty()))
        }
        fun json() = "[$peopleOn,$ai,$radarAlarm,$cameraAlarm,$allowed,"+front.json()+","+rear.json()+
            (drive?.let { ","+it.fields.joinToString(",","[","]") } ?: "")+"]"
    }

    fun write(out:DataOutputStream, state:State) {
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeLong(++sequence)
            writeBoolean(state.peopleOn)
            writeByte(state.ai)
            writeByte(state.radarAlarm)
            writeByte(state.cameraAlarm)
            writeBoolean(state.allowed)
            for (v in listOf(state.front,state.rear)) {
                writeShort(v.people); writeShort(v.age)
                writeInt(v.image.size); write(v.image)
            }
            state.drive?.fields?.forEach { writeByte(it) }
        }
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key)
        val iv=cipher.iv
        require(iv.size==12)
        val sealed=cipher.doFinal(bytes.toByteArray())
        out.writeByte(PREFIX); out.writeInt(sealed.size); out.write(iv); out.write(sealed)
    }

    fun read(input:DataInputStream):State {
        val size=input.readInt()
        require(size in 45..(2*MAX_IMAGE+53))
        val iv=ByteArray(12).also(input::readFully)
        val sealed=ByteArray(size).also(input::readFully)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,iv))
        val src=DataInputStream(ByteArrayInputStream(cipher.doFinal(sealed)))
        require(src.readLong()==sequence+1)
        fun view():View {
            val count=src.readShort().toInt()
            val age=src.readUnsignedShort()
            val n=src.readInt()
            require(n in 0..MAX_IMAGE && n <= src.available())
            return View(count,age,ByteArray(n).also(src::readFully))
        }
        val state=State(src.readBoolean(),src.readUnsignedByte(),src.readUnsignedByte(),
            src.readUnsignedByte(),src.readBoolean(),view(),view())
        require(src.available()==0 || src.available()==8)
        val extra=if(src.available()==8) Drive(src.readUnsignedByte(),src.readUnsignedByte(),
            src.readUnsignedByte(),src.readUnsignedByte(),src.readUnsignedByte(),src.readUnsignedByte(),
            src.readUnsignedByte(),src.readUnsignedByte()) else null
        sequence++
        return state.copy(drive=extra)
    }

    companion object {
        const val PREFIX=3
        const val STATUS=0x78
        const val PREVIEW=0x79
        const val PAUSE=0x7a
        const val MAX_IMAGE=48*1024
    }
}
