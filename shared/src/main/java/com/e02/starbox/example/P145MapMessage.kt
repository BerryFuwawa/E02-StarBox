package com.e02.starbox.example

import android.os.Bundle
import android.os.Parcel
import com.e02.starbox.example.CarPlayLiveNavigation.Focus
import com.e02.starbox.example.CarPlayLiveNavigation.Guide
import com.e02.starbox.example.CarPlayLiveNavigation.Unavailable

/** Android 9 EAS map messages. Only the stock service loads the OEM parcelable classes. */
internal object P145MapMessage {
    private const val BASE = "com.ecarx.sdk.navi.model.base.NaviBaseModel"
    private const val SERVICE = "com.ecarx.sdk.navi.model.service."
    private const val MAP = "com.ecarx.eas.mapsdk.model."
    private const val INFO = MAP + "MapClientInfo"
    private const val STATUS = 3411
    private const val VERSION = 0x02020005 // SDK 2.2.5
    private const val END = 1023

    private fun Parcel.header(type: String, protocol: Int = 0, pkg: String = "", callback: Int = 0) {
        // EASTransferModel writes the type name followed by a Parcelable with its own class name.
        writeString(type)
        writeString(type)
        writeInt(protocol)
        writeInt(callback)
        writeInt(10)
        writeString(pkg)
        val extras = Bundle()
        if (protocol == STATUS) extras.putInt("NAVI_OPENAPI_VERSION", VERSION)
        writeBundle(extras)
        writeInt(-1)
        if (protocol >= 10) writeLong(0)
    }

    private data class Header(val protocol: Int, val callback: Int, val pkg: String?, val vendor: Int)

    private fun Parcel.headerFor(type: String, reason: String): Header {
        if (readString() != type || readString() != type || dataAvail() < 24) throw Unavailable(reason)
        val protocol = readInt()
        val callback = readInt()
        readInt() // protocol version
        val pkg = readString()
        readBundle()
        if (dataAvail() < if (protocol >= 10) 12 else 4) throw Unavailable(reason)
        val vendor = readInt()
        if (protocol >= 10) readLong()
        return Header(protocol, callback, pkg, vendor)
    }

    fun registration(parcel: Parcel, pkg: String) = parcel.header(INFO, pkg = pkg)

    fun confirmRegistration(parcel: Parcel, pkg: String) {
        val info = parcel.headerFor(INFO, "REGISTER_REJECTED")
        if (info.pkg != pkg || info.vendor != pkg.hashCode()) throw Unavailable("REGISTER_REJECTED")
    }

    fun confirmRemoval(parcel: Parcel) {
        parcel.headerFor(BASE, "RELEASE_FAILED")
    }

    fun statusRequest(parcel: Parcel, pkg: String) = parcel.header(BASE, STATUS, pkg)

    class Status(val guide: Int, val focus: Focus)

    fun status(parcel: Parcel, pkg: String): Status = with(parcel) {
        val response = headerFor(SERVICE + "RspNaviStatus", "STATUS_REJECTED")
        if (response.protocol != STATUS || readString() != SERVICE + "NaviStatus" || dataAvail() < 64)
            throw Unavailable("STATUS_REJECTED")
        readInt() // map type
        readInt() // map visibility
        val guide = readInt()
        repeat(6) { readInt() } // route, traffic, zoom, view, theme and map owner
        val owner = readInt()
        Status(guide, when (guide) {
            -1 -> Focus.INITIALIZING
            0, 1 -> if (owner == pkg.hashCode()) Focus.OWN else Focus.OTHER
            2, 3 -> Focus.IDLE
            else -> Focus.UNCONFIRMED
        })
    }

    fun guideRequest(parcel: Parcel): Int =
        parcel.headerFor(MAP + "request.GetGuideInfoRequest", "STATUS_REJECTED").callback

    fun guideUnavailable(parcel: Parcel, callback: Int) = with(parcel) {
        header("com.ecarx.sdk.navi.model.base.NaviErrorModel", callback = callback)
        writeInt(10032) // NaviResultCode.RESULT_FAIL
        writeString(null)
        writeInt(0)
        writeString(null)
    }

    fun guide(parcel: Parcel, value: Guide, callback: Int = 0) = with(parcel) {
        header(MAP + "response.GuidingInfoModel", callback = callback)
        writeInt(0) // normal guidance
        writeInt(value.turn)
        writeString(null)
        writeInt(value.remaining ?: 0)
        writeInt(value.remainingSeconds ?: 0)
        writeInt(value.metres)
        writeInt(0)
        writeString(value.nextRoad)
        writeString(value.currentRoad)
        writeFloat(0f)
        writeInt(0)
        writeInt(0) // no service areas
        val markers = value.markers
        writeInt(if (markers?.camera != null) 1 else 0) // surveillance, never a speed limit
        writeInt(0) // no measured speed limit
        writeInt(0) // no measured camera distance
        writeDouble(0.0)
        writeDouble(0.0)
        writeInt(0)
        writeInt(0)
        writeByte(0)
        writeInt(0)
        writeString(null)
        writeInt(0)
        writeInt(0)
        writeString(null)
        writeInt(0)
        writeParcelable(null, 0) // guide point
        writeParcelable(null, 0) // via point
        writeInt(0)
        writeInt(0)
        if (markers == null || markers.status == 0) {
            writeParcelable(null, 0)
        } else {
            writeString(MAP + "base.RedGreenLight")
            writeInt(markers.status)
            writeInt(markers.lightDirection)
            writeInt(markers.seconds)
            writeInt(0) // no wait-round estimate
        }
    }

    fun lanes(parcel: Parcel, icons: List<Int>) = with(parcel) {
        header(MAP + "response.LanesInfo")
        writeByte(if (icons.isEmpty()) 0 else 1)
        writeInt(icons.size)
        icons.forEachIndexed { index, icon ->
            writeInt(1) // typed list item present
            writeInt(index)
            writeInt(icon)
        }
    }

    fun end(parcel: Parcel, arrived: Boolean) = with(parcel) {
        header(MAP + "response.GuideStateModel", END)
        writeInt(if (arrived) 2 else 1)
    }
}
