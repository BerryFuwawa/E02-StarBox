package com.shilapi.xcertplay

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.WindowManager
import com.shilapi.xcertplay.airplay.*
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.location.AndroidCarPlayLocationProvider
import com.shilapi.xcertplay.orchestration.*
import com.shilapi.xcertplay.transport.*

internal class StartupProjection(
    val controller: CarPlayController,
    val sink: AndroidMediaSink,
    val display: CarPlaySessionDisplay,
    val wireless: Boolean,
)

/** Same receiver, settings, pairing store and audio pipeline as the interactive host. */
internal fun Context.prepareProjection(listener: AirPlaySessionListener, status: (CarPlayStatus) -> Unit,
        startupAddress: String, fps: Int, lighten: Boolean): StartupProjection {
    val wirelessEnabled = DiPlayPreferences.autoConnectWireless(this)
    val microphoneAvailable = true
    val airPlayIdentity = AirPlayPersistence.loadIdentity(this)
    val smoothVideo = AirPlayPersistence.loadSmoothVideo(this)
    val hevcSoftwareDecoderEnabled = android.os.Build.VERSION.SDK_INT >= 29 &&
        AirPlayPersistence.loadHevcSoftwareDecoderEnabled(this)
    val sessionHevc = HevcSupport.usable(AirPlayPersistence.loadHevcEnabled(this),
        hevcSoftwareDecoderEnabled, HevcSupport.decoders())
    val advancedAudioChannelMapping = resources.getBoolean(R.bool.config_advanced_audio_channel_mapping) &&
        AirPlayPersistence.loadAdvancedAudioChannelMapping(this)
    val navigationStreamType = AirPlayPersistence.loadNavigationStreamType(this)
    val rightHandDrive = AirPlayPersistence.loadRightHandDrive(this)
    val hideTopBar = AirPlayPersistence.loadHideTopBar(this)
    val hideBottomBar = AirPlayPersistence.loadHideBottomBar(this)
    fun normalizedManufacturer() = AirPlayPersistence.loadManufacturer(this).trim().ifBlank { AirPlayPersistence.DEFAULT_MANUFACTURER }
    fun normalizedModel() = AirPlayPersistence.loadModel(this).trim().ifBlank { AirPlayPersistence.DEFAULT_MODEL }
    val mfiTarget = AirPlayPersistence.loadMfiTarget(this)
    val mfiI2cPath = AirPlayPersistence.loadMfiI2cPath(this)
    val remoteMfiServer = AirPlayPersistence.loadRemoteMfiServer(this)
    val remoteMfiToken = AirPlayPersistence.loadRemoteMfiToken(this)
    val locationReportingEnabled = AirPlayPersistence.loadLocationReportingEnabled(this)
    val wirelessHotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
    val existingWifiSsid = AirPlayPersistence.loadExistingWifiSsid(this)
    val existingWifiPassphrase = AirPlayPersistence.loadExistingWifiPassphrase(this)
    val existingWifiInterface = AirPlayPersistence.loadExistingWifiInterface(this)
    val manualHotspotSsid = AirPlayPersistence.loadManualHotspotSsid(this)
    val manualHotspotPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(this)
    val manualHotspotBand = AirPlayPersistence.loadManualHotspotBand(this)
    val manualHotspotChannel = AirPlayPersistence.loadManualHotspotChannel(this)
    val manualHotspotSecurity = AirPlayPersistence.loadManualHotspotSecurity(this)
    val manualHotspotInterface = AirPlayPersistence.loadManualHotspotInterface(this)
    val config = CarPlayRuntimeConfig(
        mfiTarget = mfiTarget,
        ch341Devices = if (mfiTarget == MfiTarget.USB_CH341) {
            listOf(UsbDeviceId(0x1a86, 0x5512))
        } else {
            emptyList()
        },
        // The CP latches its I2C address from the RST level at its own power-up, so the host must
        // not pulse RST before discovery. Driving D0 re-latches the part onto the alternate
        // address (0x10), where the accessory certificate is not readable. Leave RST at its
        // hardware pull (VCC -> 0x11) and let the scanner find the part with its certificate.
        // Set this back to 0 to restore the D0 pulse.
        ch341MfiResetGpio = null,
        linuxI2cPath = if (mfiTarget == MfiTarget.I2C) mfiI2cPath.trim() else null,
        remoteMfiServer = remoteMfiServer.trim().takeIf { it.isNotEmpty() },
        remoteMfiToken = remoteMfiToken.takeIf { it.isNotEmpty() },
        identification = Iap2IdentificationConfig(
            name = "DiPlay",
            modelIdentifier = normalizedModel(),
            manufacturer = normalizedManufacturer(),
            serialNumber = "DIPLAY-" + DiPlayBootstrap.deviceId(airPlayIdentity).replace(":", ""),
            firmwareVersion = "0.1.0",
            hardwareVersion = "1.0",
            carPlayUsbInterfaceNumber = 3,
            locationInformationEnabled = locationReportingEnabled,
            vehicleStatusEnabled = com.shilapi.xcertplay.hud.BydOutputSettings.batteryToIphoneActive(this),
            chargingConnectors = com.shilapi.xcertplay.hud.BydOutputSettings.chargingConnectors(this),
            vehicleSpeedEnabled = locationReportingEnabled &&
                (com.shilapi.xcertplay.hud.BydOutputSettings.wheelSpeedToIphoneActive(this) || EcarxWheelSpeed.present()),
        ),
        label = "DiPlay",
        hostName = "diplay-" + DiPlayBootstrap.deviceId(airPlayIdentity).replace(":", "").lowercase(),
        hostMac = DiPlayBootstrap.deviceId(airPlayIdentity).split(":").map { it.toInt(16).toByte() }.toByteArray(),
        wirelessBluetoothDeviceAddress = startupAddress,
        transport = if (wirelessEnabled) CarPlayTransport.WIRELESS else CarPlayTransport.WIRED,
        wirelessHotspotMode = wirelessHotspotMode,
        wifiP2pPreferredChannel = AirPlayPersistence.loadWifiP2pPreferredChannel(this),
        manualHotspotSsid = manualHotspotSsid,
        manualHotspotPassphrase = manualHotspotPassphrase,
        manualHotspotBand = manualHotspotBand,
        manualHotspotChannel = manualHotspotChannel,
        manualHotspotSecurity = manualHotspotSecurity,
        manualHotspotInterface = manualHotspotInterface,
        existingWifiSsid = existingWifiSsid,
        existingWifiPassphrase = existingWifiPassphrase,
        existingWifiInterface = existingWifiInterface.trim().takeIf { it.isNotEmpty() },
        locationReportingEnabled = locationReportingEnabled,
        availableCurrentMilliAmps = AirPlayPersistence.loadUsbChargingCurrent(this).milliAmps,
    )
    val screen = getSystemService(WindowManager::class.java).defaultDisplay
    val metrics = android.util.DisplayMetrics().also { screen.getRealMetrics(it) }
    val width = metrics.widthPixels
    val height = FlymeProjectionWindow.height(width, metrics.heightPixels, hideTopBar, hideBottomBar, 0, 0)
    val (maxWidth, maxHeight) = AirPlayPersistence.loadMaximumDetectedDisplay(this)
    val physical = AirPlayDisplaySettings.resolvePhysicalSizeMm(
        currentWidthPixels = width, currentHeightPixels = height,
        maximumWidthPixels = maxOf(maxWidth, width), maximumHeightPixels = maxOf(maxHeight, height),
        referenceMillimeters = AirPlayPersistence.loadWidthPhysicalMm(this),
        basis = AirPlayPersistence.loadPhysicalSizeBasis(this))
    val baseDisplay = AirPlayDisplayConfig(widthPixels = width, heightPixels = height,
        widthPhysicalMm = physical.widthMm, heightPhysicalMm = physical.heightMm,
        fps = fps, primaryInputDevice = if (AndroidTvInputMode.shouldUseKnobAsPrimaryInput(this)) 3 else 1)
    data class CanvasSupport(val supported: Boolean, val reason: String, val details: String)

    fun decoderCanvasSupport(display: AirPlayDisplayConfig): CanvasSupport = try {
        val mime = if (sessionHevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        // Match MediaCodec.createDecoderByType's first suitable decoder; do not silently force
        // an enlarged stream through a software decoder on a slower head unit.
        val decoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
            !it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, ignoreCase = true) }
        }
        if (decoder == null) {
            CanvasSupport(false, "no_decoder", "Decoder capability mime=$mime result=no_decoder")
        } else {
            val hardware = if (Build.VERSION.SDK_INT >= 29) decoder.isHardwareAccelerated
                else !decoder.name.startsWith("OMX.google.") && !decoder.name.startsWith("c2.android.")
            val video = decoder.getCapabilitiesForType(mime).videoCapabilities
            val sizeSupported = video?.isSizeSupported(display.widthPixels, display.heightPixels) == true
            val rateSupported = sizeSupported && video?.areSizeAndRateSupported(
                display.widthPixels, display.heightPixels, display.fps.toDouble()) == true
            val reason = when {
                !hardware -> "software_decoder"
                sessionHevc && hevcSoftwareDecoderEnabled -> "software_hevc_selected"
                video == null -> "no_video_capabilities"
                !sizeSupported -> "canvas_dimensions_unsupported"
                !rateSupported -> "frame_rate_unsupported"
                else -> "supported"
            }
            CanvasSupport(reason == "supported", reason,
                "Decoder capability codec=${decoder.name} mime=$mime hardware=$hardware " +
                    "sizeSupported=$sizeSupported rateSupported=$rateSupported " +
                    "widths=${video?.supportedWidths} heights=${video?.supportedHeights} " +
                    "alignment=${video?.widthAlignment}x${video?.heightAlignment} " +
                    "fpsRange=${video?.supportedFrameRates} result=$reason")
        }
    } catch (error: Exception) {
        CanvasSupport(false, "capability_query_${error.javaClass.simpleName}",
            "Decoder capability query failed error=${error.javaClass.simpleName}")
    }
    fun largerCanvasSupport(display: AirPlayDisplayConfig): CanvasSupport =
        if (maxOf(display.widthPixels, display.heightPixels) > 3840 || minOf(display.widthPixels, display.heightPixels) > 2160) {
            CanvasSupport(false, "canvas_4k_limit", "Decoder capability check skipped: canvas exceeds enlargement limit")
        } else decoderCanvasSupport(display)
    val requested = CarPlayDisplayScale.applyPercent(baseDisplay, AirPlayPersistence.loadDisplayScalePercent(this))
    val enlarged = requested.widthPixels > width || requested.heightPixels > height
    val scaledDisplay = if (enlarged && (lighten || !largerCanvasSupport(requested).supported)) baseDisplay else requested
    val nativeMasks = AirPlayPersistence.loadBlackCornerRadiusDp(this) == CarPlayBlackCornerOverlay.IPHONE_MASK
    val disableSafeArea = AirPlayPersistence.loadMainDisplayDisableSafeArea(this) || nativeMasks
    val display = scaledDisplay.copy(
        safeArea = if (disableSafeArea) null else AirPlaySafeArea.toInsets(
            mapping = AirPlayPersistence.loadSafeAreaRect(this, width, height),
            activityWidthPixels = width, activityHeightPixels = height,
            displayWidthPixels = scaledDisplay.widthPixels, displayHeightPixels = scaledDisplay.heightPixels),
        safeAreaDrawOutside = !nativeMasks && AirPlayPersistence.loadSafeAreaDrawOutside(this),
        mainDisplayCornerMasks = if (disableSafeArea) true else null,
        mainDisplayDisableSafeArea = disableSafeArea, useIphoneCornerMask = nativeMasks)
    val areas = CarPlayViewAreas.build(display.widthPixels, display.heightPixels, listOf(
        CarPlayViewAreas.Screen(display.widthPixels, display.heightPixels, portrait = height > width)),
        CarPlayDock.load(this), { null }, startPortrait = height > width,
        sidePanel = SidePanelSettings.enabled(this), rightHandDrive = rightHandDrive)
    val declared = if (areas == null) display else display.copy(viewAreas = areas.areas, initialViewArea = areas.current)
    val (iconSize, icon) = checkNotNull(AirPlayIconSizing.fit(StarboxCarPlay.desktopPng(this)))
    val carBluetoothAudio = AirPlayPersistence.loadCarBluetoothAudio(this)
    val airPlayConfig = AirPlayConfig(
        deviceName = "DiPlay",
        deviceId = DiPlayBootstrap.deviceId(airPlayIdentity),
        btMac = DiPlayBluetooth.localAddress(this) ?: DiPlayBootstrap.deviceId(airPlayIdentity),
        sourceVersion = "950.7.1",
        main = declared,
        cluster = null,
        rightHandDrive = rightHandDrive,
        hevc = sessionHevc,
        microphone = microphoneAvailable,
        microphoneOpus = com.shilapi.xcertplay.media.OpusEncoderSupport.isAvailable(),
        manufacturer = normalizedManufacturer(),
        model = normalizedModel(),
        oemLabel = StarboxCarPlay.DESKTOP_LABEL,
        icons = listOf(AirPlayIcon(iconSize, iconSize, icon)),
        videoInCar = com.shilapi.xcertplay.hud.BydOutputSettings.videoWhileParkedActive(this),
        mainBufferedAudio = AirPlayPersistence.loadMainBufferedAudio(this),
        speechWithout8And16Khz = AirPlayPersistence.loadSpeechWithout8And16Khz(this),
        callAtCallRate = AirPlayPersistence.loadCallAtCallRate(this),
        disableAudioOutput = carBluetoothAudio,
    )
    val videoWidth = declared.widthPixels
    val videoHeight = declared.heightPixels
    val renderer = AndroidMediaSink(
        startupVideo = true,
        surface = null,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        preferSoftwareHevcDecoder = hevcSoftwareDecoderEnabled,
        advancedAudioChannelMapping = advancedAudioChannelMapping,
        audioFocusEnabled = AirPlayPersistence.loadAudioFocusEnabled(this),
        audioFocusAutoYield = AirPlayPersistence.loadAudioFocusAutoYield(this),
        mediaChannel = AirPlayPersistence.loadMediaAudioChannel(this),
        navigationChannel = AirPlayPersistence.loadNavigationAudioChannel(this),
        navigationAttenuationDb = AirPlayPersistence.loadNavigationAudioAttenuationDb(this),
        context = this,
        navigationStreamType = navigationStreamType,
        mediaBufferMillis = AirPlayPersistence.loadMediaBufferMillis(this, wireless = wirelessEnabled),
        onAudioDiagnostic = { message ->
            if (StarboxCarPlay.embedded(this)) {
                com.shilapi.xcertplay.media.NavigationAudioRoute.event(message)?.let { event ->
                    com.e02.starbox.example.E02PlayDiagnostics.recordNavigationAudioRoute(event)
                }
            }
        },
        onMediaAudioChanged = CarPlayMediaKeys::onMediaAudioChanged,
        callEchoCancellation = AirPlayPersistence.loadCallEchoCancellation(this),
        callVoiceFilter = AirPlayPersistence.loadCallVoiceFilter(this),
        callSpeakerphone = { AirPlayPersistence.loadCallSpeakerphone(this) },
        // Only a SurfaceView honours release timestamps; smooth video always selects one.
        videoPacingDelayMillis = if (smoothVideo) smoothVideoDelayMillis(fps) else 0,
        mainVideoFrameRate = fps,
        vendorLowLatencyDecoder = AirPlayPersistence.loadLowLatencyDecoder(this),
        mtkDecoderTuningEnabled = AirPlayPersistence.loadMtkDecoderTuning(this),
        navigationPromptAudioFocus = AirPlayPersistence.loadNavigationPromptAudioFocus(this),
    )
    try {
        val locationProvider: Iap2LocationProvider? =
            when {
                !config.locationReportingEnabled -> null
                config.identification.vehicleSpeedEnabled &&
                    !com.shilapi.xcertplay.hud.BydOutputSettings.wheelSpeedToIphoneActive(this) ->
                    // ECARX: the head unit has no GPS of its own, so only the wheel speed goes to the iPhone.
                    VehicleSpeedLocationProvider(
                        EcarxWheelSpeed.NoPosition,
                        EcarxWheelSpeed.attach(applicationContext),
                        log = {},
                    )
                config.identification.vehicleSpeedEnabled -> VehicleSpeedLocationProvider(
                    AndroidCarPlayLocationProvider(this),
                    com.shilapi.xcertplay.hud.BydNavigationOutputs.wheelSpeed(applicationContext),
                    log = {},
                )
                else -> AndroidCarPlayLocationProvider(this)
            }
        val media = CarPlayMediaEngine(sink = renderer, microphoneEnabled = microphoneAvailable)
        val pairings = AirPlayPersistence.loadPairings(this) { id, key ->
            AirPlayPersistence.savePairing(this, id, key)
        }
        val next = CarPlayController(
            context = this,
            config = config,
            airPlayConfig = airPlayConfig,
            identity = airPlayIdentity,
            pairings = pairings,
            listener = listener,
            media = media,
            reportStatus = status,
            followApplicationTheme = StarboxCarPlay.embedded(this),
            enableE02PlayNavigation = android.os.Build.DEVICE.equals("IHU039G", ignoreCase = true),
            loadPairRecord = { AirPlayPersistence.loadLockdownRecord(this) },
            savePairRecord = { record -> AirPlayPersistence.saveLockdownRecord(this, record) },
            clearPairRecord = { AirPlayPersistence.clearLockdownRecord(this) },
            locationProvider = locationProvider,
            vehicleStatusProvider = if (com.shilapi.xcertplay.hud.BydOutputSettings.batteryToIphoneActive(this)) {
                com.shilapi.xcertplay.hud.BydNavigationOutputs.batteryStatus(applicationContext)
            } else {
                null
            },
        )
        return StartupProjection(next, renderer, CarPlaySessionDisplay(videoWidth, videoHeight, screen.rotation,
            hideTopBar, hideBottomBar, width, height, viewAreas = areas), wirelessEnabled)
    } catch (e: Exception) {
        renderer.close()
        throw e
    }
}
