package com.srj.ltdz

import com.srj.ltdz.core.Board
import com.srj.ltdz.core.Calibration
import com.srj.ltdz.core.Entry
import com.srj.ltdz.core.Field
import com.srj.ltdz.core.FreqRange
import com.srj.ltdz.core.FreqUnit
import com.srj.ltdz.core.Language
import com.srj.ltdz.core.Panel
import com.srj.ltdz.core.Protocol
import com.srj.ltdz.core.Sample
import com.srj.ltdz.core.Scale
import com.srj.ltdz.core.SimBoard
import com.srj.ltdz.core.SweepParams
import com.srj.ltdz.core.Trace
import com.srj.ltdz.core.Translator
import com.srj.ltdz.usb.Ch34xSerialTransport
import com.srj.ltdz.usb.FtdiSerialTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class CoreTest {

    @Test
    fun sweepCommandHasAllFourFields() {
        val p = SweepParams.create(35_000_000L, 1_000_000_000L, 101).getOrThrow()
        assertEquals(9_650_000L, p.stepHz())
        val cmd = Protocol.encodeSweep(p, 0)
        assertEquals(0x8F.toByte(), cmd[0])
        assertEquals("x003500000009650000101000", String(cmd, 1, cmd.size - 1, Charsets.US_ASCII))
        assertEquals(Protocol.SWEEP_FIELDS_LEN, cmd.size - 2)
    }

    @Test
    fun fixedFrequencyAndMeasureCommands() {
        assertEquals(
            "\u008ff010000000",
            String(Protocol.encodeFixedFrequency(100_000_000L), Charsets.ISO_8859_1),
        )
        assertEquals(
            "\u008ff000000000",
            String(Protocol.encodeFixedFrequency(0L), Charsets.ISO_8859_1),
        )
        assertEquals("\u008fm", String(Protocol.encodeMeasure(), Charsets.ISO_8859_1))
    }

    @Test
    fun stepWrapLimitRequires438PointsFullRange() {
        assertEquals(438, SweepParams.minPoints(Protocol.MIN_FREQ_HZ, Protocol.MAX_FREQ_HZ))
        assertTrue(SweepParams.create(Protocol.MIN_FREQ_HZ, Protocol.MAX_FREQ_HZ, 437).isFailure)
        val ok = SweepParams.create(Protocol.MIN_FREQ_HZ, Protocol.MAX_FREQ_HZ, 438).getOrThrow()
        assertTrue(ok.stepHz() <= Protocol.MAX_STEP_HZ)
        assertEquals(42, SweepParams.minPoints(100_000_000L, 500_000_000L))
        assertEquals(2, SweepParams.minPoints(100_000_000L, 105_000_000L))
        assertEquals(3, SweepParams.minPoints(100_000_000L, 110_000_000L))
    }

    @Test
    fun segmentsCoverSweepExactly() {
        val p = SweepParams.create(35_000_000L, 1_000_000_000L, 101).getOrThrow()
        val a = p.segment(0, 40)
        val b = p.segment(40, 61)
        assertEquals(p.stepHz(), a.stepHz())
        assertEquals(p.stepHz(), b.stepHz())
        assertEquals(p.freqAt(39), a.freqAt(39))
        assertEquals(p.freqAt(40), b.freqAt(0))
        assertEquals(p.freqAt(100), b.freqAt(60))
        assertEquals(p.points, a.points + b.points)
    }

    @Test
    fun decodesLittleEndianSamplePairs() {
        val p = SweepParams.create(35_000_000L, 40_000_000L, 2).getOrThrow()
        val bytes = byteArrayOf(
            0x96.toByte(), 0x00, 0x97.toByte(), 0x01,
            0xB6.toByte(), 0x00, 0xB6.toByte(), 0x00,
        )
        val samples = Protocol.decodeSweep(bytes, bytes.size, p)
        assertEquals(Sample(150, 407), samples[0])
        assertEquals(Sample(182, 182), samples[1])
    }

    @Test
    fun standardCalibrationMatchesReferenceScale() {
        val c = Calibration.standard()
        assertTrue(abs(c.rawToDbm(486.0) - 5.7) < 0.1)
        assertTrue(abs(c.rawToDbm(148.0) + 58.0) < 0.5)
        assertTrue(c.isTrusted(400.0, 3_000_000_000L))
        assertTrue(c.isTrusted(144.0, 100_000_000L))
        assertEquals(c, Calibration.fromToml(c.toToml()))
    }

    @Test
    fun calibrationFitIgnoresNoiseFloor() {
        val ladder = listOf(
            -56.0 to 150.4, -50.0 to 150.8, -42.0 to 152.6, -36.0 to 153.9,
            -32.5 to 168.0, -30.0 to 184.9, -26.5 to 214.6, -22.0 to 254.1,
            -19.1 to 281.4, -16.0 to 305.6, -12.5 to 337.1, -10.0 to 359.4,
            -6.5 to 388.7, -4.0 to 408.7, -2.0 to 424.7,
        )
        val c = Calibration.fit(ladder, 35_000_000L, 60_000_000L).getOrThrow()
        assertTrue(abs(c.countsPerDb - 8.55) < 0.1)
        assertTrue(abs(c.rawAt0Dbm - 443.3) < 1.0)
        assertEquals(168.0, c.minRaw, 0.0)
        assertEquals(424.7, c.maxRaw, 0.0)
    }

    @Test
    fun scaleFitAndFollowWorkAsBenchAnalyzer() {
        val s = Scale.fit(142f, 177f, 8)
        assertTrue(s.bottom() <= 142f && s.top >= 177f)
        assertEquals(0f, s.top % s.perDiv, 0.001f)

        val f = Scale.fit(100f, 200f, 8)
        assertEquals(f, f.follow(110f, 190f))
        assertNotEquals(f, f.follow(100f, 400f))
        assertNotEquals(f, f.follow(150f, 155f))
    }

    @Test
    fun traceAveragingHoldAndPeaks() {
        val p = SweepParams.create(35_000_000L, 135_000_000L, 12).getOrThrow()
        val t = Trace(p)
        t.apply(0, listOf(10, 80, 10, 10, 10, 60, 10, 10, 10, 70, 71, 10).map { Sample(it, it) }, 1)
        assertEquals(listOf(1, 10, 5), t.peaks(3, 2))
        assertEquals(listOf(1), t.peaks(1, 2))

        val avgTrace = Trace(SweepParams.create(35_000_000L, 45_000_000L, 5).getOrThrow())
        avgTrace.apply(0, List(5) { Sample(100, 100) }, 4)
        avgTrace.apply(0, List(5) { Sample(200, 200) }, 4)
        assertEquals(125f, avgTrace.levelAt(0), 0.001f)
        avgTrace.apply(0, List(5) { Sample(200, 200) }, 1)
        assertEquals(200f, avgTrace.levelAt(0), 0.001f)
        assertEquals(200f, avgTrace.maxHoldAt(0), 0.001f)
        assertEquals(100f, avgTrace.minHoldAt(0), 0.001f)
        avgTrace.clearHold()
        assertEquals(200f, avgTrace.minHoldAt(0), 0.001f)
    }

    @Test
    fun panelRangesAndEntryUnits() {
        val r = FreqRange(88.0, 108.0)
        assertEquals(98.0, r.center(), 0.0)
        assertEquals(20.0, r.span(), 0.0)
        val wide = FreqRange(4000.0, 4400.0).withCenter(150.0)
        assertEquals(35.0, wide.start, 0.0)
        assertEquals(265.0, wide.stop, 0.0)
        assertEquals(150.0, wide.center(), 0.0)

        val e = Entry(Field.CENTER)
        "9x8.5.2".forEach { e.push(it) }
        assertEquals("98.52", e.text)
        assertEquals(98.52, e.value(FreqUnit.MHZ))
        assertEquals(98520.0, e.value(FreqUnit.GHZ))
        assertEquals(0.09852, e.value(FreqUnit.KHZ)!!, 1e-6)
        assertNull(Entry(Field.SPAN).value(FreqUnit.MHZ))
        assertEquals("0.1", Panel.formatLevel(0.1))
    }

    @Test
    fun simBoardSweepAndGeneratorQuirk() {
        val board = Board(SimBoard())
        val params = SweepParams.create(900_000_000L, 980_000_000L, 81).getOrThrow()
        val seen = ArrayList<Sample>()
        val sweep = board.sweepWithProgress(params) { first, pts ->
            assertEquals(seen.size, first)
            seen.addAll(pts)
        }
        assertEquals(sweep.samples, seen)
        assertEquals(81, seen.size)
        // Peak near 940 MHz is index 40.
        assertTrue(sweep.samples[40].ch1 > 280)

        // Turning off then setting frequency works because Board sends f twice.
        board.setFixedFrequency(0L)
        assertTrue(board.measure() < 200)
        board.setFixedFrequency(940_000_000L)
        assertTrue(board.measure() > 280)
    }

    @Test
    fun ch340AndFtdiBaudRateDivisorsAreAccurate() {
        val (a57600, b57600) = Ch34xSerialTransport.computeBaudRegisters(57_600)
        assertEquals(0x9883, a57600)
        assertEquals(0x10, b57600)
        // Verify effective baud rate from CH340 6MHz clock: 6_000_000 / (256 - 0x98) = 57692.3 (0.16% error)
        val eff57600 = 6_000_000.0 / (256 - (a57600 ushr 8))
        assertTrue(abs(eff57600 - 57_600.0) / 57_600.0 < 0.005)

        val (a115200, _) = Ch34xSerialTransport.computeBaudRegisters(115_200)
        assertEquals(0xCC83, a115200)

        val (a9600, _) = Ch34xSerialTransport.computeBaudRegisters(9_600)
        assertEquals(0xB282, a9600)

        val (ftdiVal, _) = FtdiSerialTransport.computeBaudDivisor(57_600)
        assertEquals(52, ftdiVal and 0x3FFF) // 3_000_000 / 57_600 = 52.08
    }

    @Test
    fun localeCatalogsMatchAndTranslate() {
        val enFile = File("src/main/assets/locales/en.toml")
        val en = Translator.parseTomlCatalog(enFile.readText(Charsets.UTF_8))
        assertTrue(en.isNotEmpty())

        val trEn = Translator(en)
        assertEquals("Unknown text", trEn.tr("Unknown text"))
        assertFalse(en.keys.any { it.isEmpty() })
        assertEquals(Language.EN, Language.fromSystemLocale("en_US.UTF-8"))
        assertEquals(Language.EN, Language.fromSystemLocale("pt_BR.UTF-8"))
    }
}
