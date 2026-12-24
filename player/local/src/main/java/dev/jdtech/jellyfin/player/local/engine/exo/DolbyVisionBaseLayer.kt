package dev.jdtech.jellyfin.player.local.engine.exo

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import timber.log.Timber

/**
 * Dolby Vision profiles 7 and 8 carry a base layer that an HEVC decoder plays on its own.
 *
 * Profile 7 is the dual-layer format of UHD Blu-ray remuxes. Its base layer is plain HDR10 HEVC
 * (`bl_signal_compatibility_id` 6, the only one profile 7 allows); the enhancement layer and the
 * RPU ride in NAL unit types 62 and 63, which an HEVC decoder skips. media3 plays the base layer of
 * profiles 4 and 8 on an HEVC decoder when there is no Dolby Vision decoder, but not of profile 7
 * (`MediaCodecUtil.getAlternativeCodecMimeType`), so on almost every Android TV device the track
 * had no decoder at all. A download then had no picture, and a stream had to be converted by the
 * server, which can stall on a large remux (#1180).
 *
 * Profile 8 is the single-layer format of most UHD Blu-ray encodes and streaming releases, with an
 * HDR10, SDR or HLG base layer and the RPU alone in NAL unit type 62. media3 falls back to HEVC for
 * it only when no decoder takes Dolby Vision; a device with a Dolby Vision decoder and a display
 * without Dolby Vision would still get the Dolby Vision decoder.
 *
 * Unless the device plays the track's profile as Dolby Vision ([playsProfile]), the track is
 * announced as HEVC instead, as other players do, so it direct-plays as HDR10 (or the SDR or HLG of
 * its base layer).
 */
@OptIn(UnstableApi::class)
internal object DolbyVisionBaseLayer {
    /**
     * media3's codecs string of a profile 7 or 8 stream, `dvhe.07.06` or `dvh1.08.06`
     * (`DolbyVisionConfig`).
     */
    private val BASE_LAYER_CODECS = Regex("""^dv(?:he|h1)\.0([78])\.""")

    /** The track's Dolby Vision profile when it is 7 or 8, the profiles with a base layer. */
    fun baseLayerProfile(format: Format): Int? {
        if (format.sampleMimeType != MimeTypes.VIDEO_DOLBY_VISION) return null
        return format.codecs?.let(BASE_LAYER_CODECS::find)?.groupValues?.get(1)?.toInt()
    }

    /**
     * The track as its HEVC base layer. The codecs string goes: it names the Dolby Vision profile,
     * and media3 would check it against the HEVC decoder's profiles. The decoder reads the profile
     * from the parameter sets, and the HDR10 colour info stays on the format.
     */
    fun asBaseLayer(format: Format): Format =
        format.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs(null).build()

    /**
     * Wraps [delegate]'s extractors. [playsProfile] is asked about the track's Dolby Vision profile
     * for each track, so a TV box moved to another TV is asked again.
     */
    class Factory(
        private val delegate: ExtractorsFactory,
        private val playsProfile: (profile: Int) -> Boolean,
    ) : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> =
            delegate.createExtractors().map(::wrap).toTypedArray()

        override fun createExtractors(
            uri: Uri,
            responseHeaders: Map<String, List<String>>,
        ): Array<Extractor> =
            delegate.createExtractors(uri, responseHeaders).map(::wrap).toTypedArray()

        override fun setSubtitleParserFactory(
            subtitleParserFactory: SubtitleParser.Factory,
        ): ExtractorsFactory = apply { delegate.setSubtitleParserFactory(subtitleParserFactory) }

        @Deprecated("Deprecated in media3")
        @Suppress("DEPRECATION")
        override fun experimentalSetTextTrackTranscodingEnabled(
            textTrackTranscodingEnabled: Boolean,
        ): ExtractorsFactory = apply {
            delegate.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
        }

        override fun experimentalSetCodecsToParseWithinGopSampleDependencies(
            codecsToParseWithinGopSampleDependencies: Int,
        ): ExtractorsFactory = apply {
            delegate.experimentalSetCodecsToParseWithinGopSampleDependencies(
                codecsToParseWithinGopSampleDependencies,
            )
        }

        override fun setParseHagcMetadata(parseHagcMetadata: Boolean): ExtractorsFactory = apply {
            delegate.setParseHagcMetadata(parseHagcMetadata)
        }

        private fun wrap(extractor: Extractor): Extractor = BaseLayerExtractor(extractor)

        // Kotlin's `by` forwards no Java default method, so each one is passed on by hand: media3
        // tells extractors apart by their underlying implementation.
        private inner class BaseLayerExtractor(private val extractor: Extractor) :
            Extractor by extractor {
            override fun getUnderlyingImplementation(): Extractor =
                extractor.underlyingImplementation

            override fun getSniffFailureDetails(): List<SniffFailure> =
                extractor.sniffFailureDetails

            override fun init(output: ExtractorOutput) {
                extractor.init(
                    object : ForwardingExtractorOutput(output) {
                        override fun track(id: Int, type: Int): TrackOutput {
                            val track = super.track(id, type)
                            return if (type == C.TRACK_TYPE_VIDEO) BaseLayerTrack(track) else track
                        }
                    },
                )
            }
        }

        private inner class BaseLayerTrack(private val track: TrackOutput) : TrackOutput by track {
            override fun durationUs(durationUs: Long) = track.durationUs(durationUs)

            override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean): Int =
                track.sampleData(input, length, allowEndOfInput)

            override fun sampleData(data: ParsableByteArray, length: Int) =
                track.sampleData(data, length)

            override fun format(format: Format) {
                val profile = baseLayerProfile(format)
                if (profile != null && !playsProfile(profile)) {
                    Timber.i(
                        "Dolby Vision profile %d (%s) without a profile %d path: playing the " +
                            "base layer",
                        profile,
                        format.codecs,
                        profile,
                    )
                    track.format(asBaseLayer(format))
                } else {
                    track.format(format)
                }
            }
        }
    }
}
