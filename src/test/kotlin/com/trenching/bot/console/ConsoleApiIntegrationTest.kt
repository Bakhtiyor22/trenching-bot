package com.trenching.bot.console

import com.trenching.bot.console.ConsoleTestData.UNKNOWN_ID
import com.trenching.bot.console.ConsoleTestData.sampleText
import com.trenching.bot.console.ConsoleTestData.variant
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.trenching.bot.console.application.ConsoleMetrics
import com.trenching.bot.console.application.RunLaunchService
import com.trenching.bot.console.application.RunSearchConsoleService
import com.trenching.bot.console.domain.PercentConversion
import com.trenching.bot.papertrading.domain.RejectionReason
import com.trenching.bot.replay.SimulationRuns
import com.trenching.bot.replay.domain.RunStorage
import com.trenching.bot.replay.domain.SellCheckNeedsTradesException
import com.trenching.bot.replay.domain.SignalSizeNeedsTradesException
import com.trenching.bot.support.DipSample
import com.trenching.bot.support.DipSampleV5
import com.trenching.bot.strategy.domain.SimulationConfig
import com.trenching.bot.support.PostgresTestDatabaseConfiguration
import java.math.BigDecimal
import com.trenching.bot.support.AdditionalClockConfiguration
import io.micrometer.core.instrument.MeterRegistry
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/** Each test uses its own dataset variant; only the first test touches the bundled sample. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "trenching.console.enabled=true",
        "spring.servlet.multipart.max-file-size=256KB",
        "spring.servlet.multipart.max-request-size=256KB",
    ],
)
@Tag("integration")
@ActiveProfiles("test")
@Import(PostgresTestDatabaseConfiguration::class, AdditionalClockConfiguration::class)
class ConsoleApiIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var json: ObjectMapper
    @Autowired private lateinit var dataSource: DataSource
    @Autowired private lateinit var meterRegistry: MeterRegistry
    @Autowired private lateinit var runs: SimulationRuns

    private val http by lazy { ConsoleHttp(port, json) }

    @Test
    fun `the sample imports once and its default run is created once`() {
        val imported = http.post("/api/datasets/samples/dip-sample-v3")
        val reimported = http.post("/api/datasets/samples/DIP_SAMPLE_V3")
        val datasetId = imported.body.path("dataset").path("id").asString()

        assertEquals(201, imported.status)
        assertTrue(imported.body.path("created").asBoolean())
        assertEquals(200, reimported.status)
        assertFalse(reimported.body.path("created").asBoolean())
        assertEquals(datasetId, reimported.body.path("dataset").path("id").asString())
        assertEquals(1, count("select count(*) from replay_datasets where id = ?", datasetId))

        val started = http.post("/api/runs", """{"datasetId":"$datasetId"}""")
        val run = started.body.path("run")
        assertEquals(201, started.status)
        assertTrue(started.body.path("created").asBoolean())
        assertDecimal(DipSample.TOTAL_PNL, run.path("realizedPnl"))
        assertEquals(5, run.path("filledCount").asInt())
        assertEquals(2, run.path("closedCount").asInt())
        assertTrue(run.path("variations").isArray && run.path("variations").isEmpty, "without the automation console a run has no variation: $run")
        assertTrue(Regex("""\d{4}-\d{2}-\d{2}T[\d:.]+Z""").matches(run.path("createdAt").asString()), run.toString())
        assertFalse(run.path("createdAt").asString().startsWith("1900-"))

        val restarted = http.post("/api/runs", """{"datasetId":"$datasetId","config":{"notional":"0.1","latencySlots":1}}""")
        assertEquals(200, restarted.status)
        assertFalse(restarted.body.path("created").asBoolean())
        assertEquals(run.path("id").asString(), restarted.body.path("run").path("id").asString())
        assertEquals(5, count("select count(*) from positions where run_id = ?", run.path("id").asString()))
        assertTrue(counter(ConsoleMetrics.RUNS, ConsoleMetrics.CREATED) >= 1)
        assertTrue(counter(ConsoleMetrics.RUNS, ConsoleMetrics.EXISTING) >= 1)
        assertTrue((meterRegistry.find(ConsoleMetrics.RUN_DURATION).timer()?.count() ?: 0) >= 2)
    }

    @Test
    fun `an out-of-range latency and the removed fee field are per-field config errors and write nothing`() {
        val datasetId = upload(variant(json, "latency"), "latency.json").path("dataset").path("id").asString()
        val runsBefore = count("select count(*) from simulation_runs")

        val rejected = http.post("/api/runs", """{"datasetId":"$datasetId","config":{"latencySlots":151,"horizonSlots":4501,"feeBps":10}}""")

        assertEquals(400, rejected.status)
        assertEquals("CONFIG_INVALID", rejected.body.path("code").asString())
        assertEquals(setOf("latencySlots", "horizonSlots", "feeBps"), rejected.body.path("fields").propertyNames().toSet())
        assertEquals("is not a configuration field", rejected.body.path("fields").path("feeBps").asString())
        assertEquals(400, http.post("/api/runs", """{"datasetId":"$datasetId","config":{"latencySlots":0}}""").status)
        assertEquals(runsBefore, count("select count(*) from simulation_runs"))
    }

    @Test
    fun `a run decided beyond the dataset's coverage is refused with 409 and stores nothing`() {
        val takeProfit = DipSample.pair(DipSample.TAKE_PROFIT)
        val decided = DipSampleV5.dataset(mapOf(takeProfit to 1006))
        val datasetId = upload(DipSampleV5.json(decided), "decided-v5.json").path("dataset").path("id").asString()
        val runsBefore = count("select count(*) from simulation_runs")
        val failedBefore = counter(ConsoleMetrics.RUNS, ConsoleMetrics.FAILED)
        val coverageEndedBefore = counter(ConsoleMetrics.RUNS, ConsoleMetrics.COVERAGE_ENDED)
        val logs = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(RunLaunchService::class.java) as Logger
        logger.addAppender(logs)

        val refused = try {
            http.post("/api/runs", """{"datasetId":"$datasetId","config":{"takeProfitBps":5000}}""")
        } finally {
            logger.detachAppender(logs)
        }

        assertEquals(409, refused.status, refused.raw)
        assertEquals("MARKET_COVERAGE_ENDED", refused.body.path("code").asString())
        assertTrue(refused.body.path("message").asString().contains(takeProfit.base.value), refused.raw)
        assertEquals(runsBefore, count("select count(*) from simulation_runs"))
        assertEquals(failedBefore, counter(ConsoleMetrics.RUNS, ConsoleMetrics.FAILED))
        assertEquals(coverageEndedBefore + 1, counter(ConsoleMetrics.RUNS, ConsoleMetrics.COVERAGE_ENDED))
        val refusal = logs.list.single()
        assertEquals(Level.WARN, refusal.level)
        val message = refusal.formattedMessage
        assertTrue(message.startsWith("Run refused: the market capture ends before the strategy's decision. code=MARKET_COVERAGE_ENDED mint=${takeProfit.base.value} decidedAt="), message)
        assertTrue(message.endsWith(" throughSlot=1006 datasetId=$datasetId"), message)
        assertTrue(Regex("decidedAt=(\\d+)").find(message)?.groupValues?.get(1)?.toLong()?.let { it > 1006 } == true, message)
    }

    @Test
    fun `the wallet-sell rule on a dataset whose observations record no trades is refused with 409 and stores nothing`() {
        val datasetId = upload(variant(json, "no-trades"), "no-trades.json").path("dataset").path("id").asString()
        val runsBefore = count("select count(*) from simulation_runs")
        val failedBefore = counter(ConsoleMetrics.RUNS, ConsoleMetrics.FAILED)
        val refusedBefore = counter(ConsoleMetrics.RUNS, ConsoleMetrics.SELL_CHECK_NEEDS_TRADES)
        val logs = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(RunLaunchService::class.java) as Logger
        logger.addAppender(logs)

        val refused = try {
            http.post("/api/runs", """{"datasetId":"$datasetId","config":{"followWalletSells":true}}""")
        } finally {
            logger.detachAppender(logs)
        }

        assertError(409, SellCheckNeedsTradesException.CODE, refused)
        assertTrue(refused.body.path("message").asString().contains("schemaVersion=3"), refused.raw)
        assertEquals(runsBefore, count("select count(*) from simulation_runs"))
        assertEquals(failedBefore, counter(ConsoleMetrics.RUNS, ConsoleMetrics.FAILED))
        assertEquals(refusedBefore + 1, counter(ConsoleMetrics.RUNS, ConsoleMetrics.SELL_CHECK_NEEDS_TRADES))
        val refusal = logs.list.single()
        assertEquals(Level.WARN, refusal.level)
        assertEquals(listOf(datasetId, "3", SellCheckNeedsTradesException.CODE), refusal.argumentArray.map(Any::toString))
        assertEquals(201, http.post("/api/runs", """{"datasetId":"$datasetId","config":{"followWalletSells":false}}""").status)
    }

    @Test
    fun `the minimum signal size on a dataset whose observations record no trades is refused with 409 and stores nothing`() {
        val datasetId = upload(variant(json, "no-trades-signal"), "no-trades-signal.json").path("dataset").path("id").asString()
        val runsBefore = count("select count(*) from simulation_runs")
        val refusedBefore = counter(ConsoleMetrics.RUNS, ConsoleMetrics.SIGNAL_SIZE_NEEDS_TRADES)

        val refused = http.post("/api/runs", """{"datasetId":"$datasetId","config":{"minSignalSol":"1.9"}}""")

        assertError(409, SignalSizeNeedsTradesException.CODE, refused)
        assertTrue(refused.body.path("message").asString().contains("schemaVersion=3"), refused.raw)
        assertEquals(runsBefore, count("select count(*) from simulation_runs"))
        assertEquals(refusedBefore + 1, counter(ConsoleMetrics.RUNS, ConsoleMetrics.SIGNAL_SIZE_NEEDS_TRADES))
    }

    @Test
    fun `a run from the preset in percents is the same run as the preset in basis points`() {
        val datasetId = upload(variant(json, "percent"), "percent.json").path("dataset").path("id").asString()
        val shared = """"notional":"0.1","minMarketCapUsd":"10000","latencySlots":1,"transactionCostSol":"0.001","maxAgeSlots":2,
            |"horizonSlots":4500,"quoteMint":"So11111111111111111111111111111111111111112"""".trimMargin()

        val inBps = http.post("/api/runs", """{"datasetId":"$datasetId","config":{$shared,"dipBps":2000,"takeProfitBps":5500,"stopLossBps":4000}}""")
        val inPercent = http.post("/api/runs", """{"datasetId":"$datasetId","presetId":"decu-dip-v2-on-dip-entry-v1",
            |"config":{$shared,"dipPercent":"20","takeProfitPercent":"55","stopLossPercent":"40"}}""".trimMargin())

        assertEquals(201, inBps.status, inBps.raw)
        assertEquals(200, inPercent.status, inPercent.raw)
        val run = inBps.body.path("run")
        assertEquals(run.path("id").asString(), inPercent.body.path("run").path("id").asString())
        assertEquals(run.path("configurationHash").asString(), inPercent.body.path("run").path("configurationHash").asString())
        val detail = http.get("/api/runs/${run.path("id").asString()}").body
        assertEquals(listOf("20", "55", "40"), listOf("dipPercent", "takeProfitPercent", "stopLossPercent").map { detail.path("config").path(it).asString() })
        val fills = detail.path("scenarios").items().map { it.path("fill") }.filter { it.isObject }
        assertTrue(fills.isNotEmpty(), detail.toString())
        fills.forEach { fill ->
            assertEquals(PercentConversion.toPercent(fill.path("feeBps").asLong()), fill.path("feePercent").asString())
            assertEquals(PercentConversion.toPercent(fill.path("priceImpactBps").asLong()), fill.path("priceImpactPercent").asString())
        }
    }

    @Test
    fun `a percent with three decimals, a conflicting percent and an unknown preset are rejected and write nothing`() {
        val datasetId = upload(variant(json, "bad-percent"), "bad-percent.json").path("dataset").path("id").asString()
        val runsBefore = count("select count(*) from simulation_runs")

        val precise = http.post("/api/runs", """{"datasetId":"$datasetId","config":{"dipPercent":"20.255"}}""")
        val conflicting = http.post("/api/runs", """{"datasetId":"$datasetId","config":{"dipBps":1500,"dipPercent":"20"}}""")
        val unknownPreset = http.post("/api/runs", """{"datasetId":"$datasetId","presetId":"made-up"}""")

        assertError(400, "INVALID_PERCENT", precise)
        assertEquals(setOf("dipPercent"), precise.body.path("fields").propertyNames().toSet())
        assertError(400, "CONFLICTING_FIELDS", conflicting)
        assertEquals(setOf("dipPercent"), conflicting.body.path("fields").propertyNames().toSet())
        assertError(400, "INVALID_REQUEST", unknownPreset)
        assertEquals("is not a known preset", unknownPreset.body.path("fields").path("presetId").asString())
        assertEquals(runsBefore, count("select count(*) from simulation_runs"))
    }

    @Test
    fun `the slot-close reference with the average trade price and an unknown reference point are field errors on referencePoint and write nothing`() {
        val datasetId = upload(variant(json, "reference-point"), "reference-point.json").path("dataset").path("id").asString()
        val runsBefore = count("select count(*) from simulation_runs")

        val combination = http.post("/api/runs", """{"datasetId":"$datasetId","config":{"referencePoint":"BUY_SLOT_CLOSE"}}""")
        val unknown = http.post("/api/runs", """{"datasetId":"$datasetId","config":{"priceMeasure":"POST_TRADE","referencePoint":"SLOT_CLOSE"}}""")

        assertEquals(400, combination.status)
        assertEquals("CONFIG_INVALID", combination.body.path("code").asString())
        assertEquals(setOf("referencePoint"), combination.body.path("fields").propertyNames().toSet())
        assertEquals(400, unknown.status)
        assertEquals(setOf("referencePoint"), unknown.body.path("fields").propertyNames().toSet())
        assertEquals(runsBefore, count("select count(*) from simulation_runs"))
    }

    @Test
    fun `a run at the close of the buy's slot is stored on engine v7, shows its reference point and hashes apart from the wallet-buy run`() {
        val datasetId = upload(variant(json, "slot-close"), "slot-close.json").path("dataset").path("id").asString()
        val walletBuy = http.post("/api/runs", """{"datasetId":"$datasetId","config":{"priceMeasure":"POST_TRADE"}}""")

        val slotClose = http.post("/api/runs", """{"datasetId":"$datasetId","config":{"priceMeasure":"POST_TRADE","referencePoint":"BUY_SLOT_CLOSE"}}""")

        assertEquals(201, walletBuy.status, walletBuy.raw)
        assertEquals(201, slotClose.status, slotClose.raw)
        val run = slotClose.body.path("run")
        assertEquals("dip-paper-v7", run.path("engineVersion").asString())
        assertEquals(1, count("select count(*) from simulation_runs where id = ?", run.path("id").asString()))
        assertNotEquals(walletBuy.body.path("run").path("configurationHash").asString(), run.path("configurationHash").asString())
        assertEquals("BUY_SLOT_CLOSE", http.get("/api/runs/${run.path("id").asString()}").body.path("config").path("referencePoint").asString())
        assertEquals("WALLET_BUY", http.get("/api/runs/${walletBuy.body.path("run").path("id").asString()}").body.path("config").path("referencePoint").asString())
    }

    @Test
    fun `a notional sent as a JSON number is rejected`() {
        val datasetId = upload(variant(json, "number"), "number.json").path("dataset").path("id").asString()

        val rejected = http.post("/api/runs", """{"datasetId":"$datasetId","config":{"notional":100}}""")

        assertEquals(400, rejected.status)
        assertEquals("CONFIG_INVALID", rejected.body.path("code").asString())
        assertTrue(rejected.body.path("fields").path("notional").asString().isNotBlank())
    }

    @Test
    fun `a run request without a dataset id is invalid`() {
        val rejected = http.post("/api/runs", "{}")

        assertEquals(400, rejected.status)
        assertEquals("INVALID_REQUEST", rejected.body.path("code").asString())
        assertTrue(rejected.body.path("fields").has("datasetId"))
    }

    @Test
    fun `a tampered checksum is rejected with the loader's message and stores nothing`() {
        val original = sampleText()
        val checksum = json.readTree(original).path("checksum").asString()
        val tampered = original.replace(checksum, "f".repeat(64))
        val datasetsBefore = count("select count(*) from replay_datasets")
        val invalidBefore = counter(ConsoleMetrics.DATASET_UPLOADS, ConsoleMetrics.INVALID)

        val rejected = http.upload(tampered.toByteArray(), "tampered.json")

        assertEquals(400, rejected.status)
        assertEquals("DATASET_INVALID", rejected.body.path("code").asString())
        assertTrue(rejected.body.path("message").asString().contains("Replay checksum mismatch"))
        assertEquals(datasetsBefore, count("select count(*) from replay_datasets"))
        assertEquals(invalidBefore + 1, counter(ConsoleMetrics.DATASET_UPLOADS, ConsoleMetrics.INVALID))
    }

    @Test
    fun `an upload is created once and a re-upload under another name returns the existing dataset`() {
        val content = variant(json, "reupload")

        val first = http.upload(content.toByteArray(), "first.json", "Reupload label")
        val second = http.upload(content.toByteArray(), "second.json")

        assertEquals(201, first.status)
        assertEquals(200, second.status)
        assertFalse(second.body.path("created").asBoolean())
        assertEquals(first.body.path("dataset").path("id").asString(), second.body.path("dataset").path("id").asString())
        assertEquals("Reupload label", second.body.path("dataset").path("name").asString())
    }

    @Test
    fun `an upload without a name is labelled with its file name`() {
        val uploaded = upload(variant(json, "unnamed"), "unnamed-dataset.json")

        assertEquals("unnamed-dataset.json", uploaded.path("dataset").path("name").asString())
    }

    @Test
    fun `empty and non-JSON uploads are invalid datasets`() {
        val empty = http.upload(ByteArray(0), "empty.json")
        val text = http.upload("not json".toByteArray(), "text.json")

        assertEquals(400, empty.status)
        assertEquals("DATASET_INVALID", empty.body.path("code").asString())
        assertEquals(400, text.status)
        assertEquals("DATASET_INVALID", text.body.path("code").asString())
    }

    @Test
    fun `UTF16 and UTF32 BOM uploads and malformed UTF8 are rejected without writes`() {
        val before = count("select count(*) from replay_datasets")
        val content = variant(json, "encoding")
        val encodings = listOf(
            byteArrayOf(0xff.toByte(), 0xfe.toByte()) + content.toByteArray(Charsets.UTF_16LE),
            byteArrayOf(0xfe.toByte(), 0xff.toByte()) + content.toByteArray(Charsets.UTF_16BE),
            byteArrayOf(0, 0, 0xfe.toByte(), 0xff.toByte()) + content.toByteArray(charset("UTF-32BE")),
            byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0, 0) + content.toByteArray(charset("UTF-32LE")),
            content.replace("variant-encoding", "variant-encoding-invalid").toByteArray() + byteArrayOf(0xc3.toByte(), 0x28),
        )

        encodings.forEach { bytes ->
            assertError(400, "DATASET_INVALID", http.upload(bytes, "encoding.json"))
            assertEquals(before, count("select count(*) from replay_datasets"))
        }
    }

    @Test
    fun `an upload over the size limit is rejected with 413`() {
        val rejected = http.upload(ByteArray(300 * 1024) { ' '.code.toByte() }, "large.json")

        assertEquals(413, rejected.status)
        assertEquals("UPLOAD_TOO_LARGE", rejected.body.path("code").asString())
    }

    @Test
    fun `unknown datasets, samples and runs are not found`() {
        assertError(404, "DATASET_NOT_FOUND", http.get("/api/datasets/$UNKNOWN_ID"))
        assertError(404, "DATASET_NOT_FOUND", http.get("/api/datasets/$UNKNOWN_ID/observations"))
        assertError(404, "SAMPLE_NOT_FOUND", http.post("/api/datasets/samples/no-such-sample"))
        assertError(404, "DATASET_NOT_FOUND", http.post("/api/runs", """{"datasetId":"$UNKNOWN_ID"}"""))
        listOf("", "/events", "/observations", "/orders", "/positions", "/report", "/chart").forEach { suffix ->
            assertError(404, "RUN_NOT_FOUND", http.get("/api/runs/$UNKNOWN_ID$suffix"))
        }
        assertError(404, "DATASET_NOT_FOUND", http.get("/api/datasets/$UNKNOWN_ID/chart?pair=${DipSample.pair(DipSample.TAKE_PROFIT).let { "${it.base.value}/${it.quote.value}" }}"))
    }

    @Test
    fun `run detail shows each scenario with its fill, selected observation and close as exact strings`() {
        val runId = startRun(variant(json, "detail"), "detail.json")

        val detail = http.get("/api/runs/$runId")

        assertEquals(200, detail.status)
        assertEquals(runId, detail.body.path("run").path("id").asString())
        assertDecimal("0.100000000000", detail.body.path("config").path("notional"))
        assertEquals(1, detail.body.path("config").path("latencySlots").asLong())
        assertDecimal("0.001000000000", detail.body.path("config").path("transactionCostSol"))
        assertTrue(detail.body.path("config").path("feeBps").isMissingNode)
        val scenarios = detail.body.path("scenarios")
        assertEquals(10, scenarios.size())
        assertTrue(scenarios.all { it.path("entryOffset").asInt() == 0 })
        val takeProfit = scenario(scenarios, DipSample.TAKE_PROFIT)
        assertEquals("FILLED", takeProfit.path("status").asString())
        assertEquals(1000, takeProfit.path("sourceSlot").asLong())
        assertEquals("TRIGGERED", takeProfit.path("watch").asString())
        assertSameDecimal("0.0000001", takeProfit.path("referencePrice"))
        assertSameDecimal("0.000000085", takeProfit.path("dipPrice"))
        assertEquals(1002, takeProfit.path("trigger").path("slot").asLong())
        assertDecimal("16800.000000000000", takeProfit.path("trigger").path("marketCapUsd"))
        assertSameDecimal("200", takeProfit.path("trigger").path("rate"))
        assertEquals(1003, takeProfit.path("selectedObservation").path("slot").asLong())
        assertTrue(takeProfit.path("rejectionReason").isNull)
        val fill = takeProfit.path("fill")
        assertDecimal("0.102250000000", fill.path("costBasis"))
        assertDecimal("0.001250000000", fill.path("fee"))
        assertEquals(125, fill.path("feeBps").asInt())
        assertEquals(0, fill.path("slippageBps").asInt())
        assertEquals(19, fill.path("priceImpactBps").asInt())
        assertDecimal("0.001000000000", fill.path("priorityFee"))
        assertEquals("CLOSED", takeProfit.path("position").path("state").asString())
        assertSameDecimal("0.00000011201248686606967374718216755569", takeProfit.path("position").path("takeProfitPrice"))
        assertSameDecimal("0.00000007323893372012247898854218647872", takeProfit.path("position").path("stopLossPrice"))
        assertEquals("TAKE_PROFIT", takeProfit.path("position").path("exitTrigger").path("reason").asString())
        assertEquals(1005, takeProfit.path("position").path("exitTrigger").path("slot").asLong())
        val close = takeProfit.path("position").path("close")
        assertDecimal(DipSample.TAKE_PROFIT_PNL, close.path("realizedPnl"))
        assertDecimal("0.001664690000", close.path("fee"))
        assertEquals(125, close.path("feeBps").asInt())
        assertDecimal("0.001000000000", close.path("transactionCost"))
        assertEquals(-22, close.path("priceImpactBps").asInt())
        assertTrue(takeProfit.path("exitUnavailableReason").isNull)
        val noDip = scenario(scenarios, DipSample.NO_DIP)
        assertEquals("REJECTED", noDip.path("status").asString())
        assertEquals("NO_DIP", noDip.path("rejectionReason").asString())
        assertTrue(noDip.path("trigger").isNull)
        val timeline = takeProfit.path("timeline")
        assertEquals(listOf("firstBuyAt", "dipAt", "entryAt", "exitTriggerAt", "exitAt"), timeline.propertyNames().toList())
        assertTrue(timeline.propertyNames().all { timeline.path(it).asString() == "2026-10-01T00:00:00Z" }, timeline.toString())
        assertEquals("2026-10-01T00:00:00Z", noDip.path("timeline").path("firstBuyAt").asString())
        assertTrue(listOf("dipAt", "entryAt", "exitTriggerAt", "exitAt").all { noDip.path("timeline").path(it).isNull })
    }

    @Test
    fun `a run and its dataset name their source, with no capture outside the capture console's profile`() {
        val runId = startRun(variant(json, "source"), "source.json")

        val source = http.get("/api/runs/$runId").body.path("source")

        val datasetId = source.path("datasetId").asString()
        assertEquals("source.json", source.path("datasetName").asString())
        assertTrue(listOf("captureId", "captureDisplayName", "caseId").all { source.path(it).isNull }, source.toString())
        assertEquals(source, http.get("/api/datasets/$datasetId").body.path("source"))
        assertTrue(http.get("/api/datasets").body.path("items").items().none { it.has("source") })
    }

    @Test
    fun `run tables list every stored record and the report downloads as an attachment`() {
        val runId = startRun(variant(json, "tables"), "tables.json")

        val events = http.get("/api/runs/$runId/events").body
        val observations = http.get("/api/runs/$runId/observations").body
        val orders = http.get("/api/runs/$runId/orders").body
        val positions = http.get("/api/runs/$runId/positions").body
        val report = http.get("/api/runs/$runId/report")

        assertEquals(11, events.size())
        assertTrue(events.all { it.path("baseDelta").isString })
        assertEquals("ACCEPTED", events.first().path("outcome").asString())
        assertEquals("BUY", events.first().path("side").asString())
        assertEquals(31, observations.size())
        assertTrue(observations.all { it.path("price").isString })
        assertTrue(observations.all { it.has("trade") && it.path("trade").isNull })
        assertEquals(10, orders.size())
        assertEquals(5, orders.count { it.path("status").asString() == "FILLED" && it.path("fill").path("executionPrice").isString })
        assertEquals(5, positions.size())
        assertEquals(2, positions.count { it.path("close").path("netProceeds").isString })
        assertTrue(positions.all { it.path("takeProfitPrice").isString && it.path("stopLossPrice").isString })
        assertEquals(200, report.status)
        assertTrue(requireNotNull(report.headers.getFirst(HttpHeaders.CONTENT_DISPOSITION)).startsWith("attachment"))
        assertEquals(runId, report.body.path("runId").asString())
    }

    @Test
    fun `an open position reports why its exit is unavailable`() {
        // Up to three slots after each buy, without the standing-curve cycle's take profit: every entry fills, and no exit can follow.
        val runId = startRun(variant(json, "open") { it.slot.value % 1000 <= 3 && it.slot.value != DipSample.STANDING_CURVE_TRIGGER_SLOT }, "open.json")
        dataSource.connection.use { connection ->
            connection.prepareStatement("update simulation_runs set report_snapshot = replace(report_snapshot, 'HORIZON_REACHED', 'NO_EXIT_FILL') where id = ?").use { statement ->
                statement.setString(1, runId)
                assertEquals(1, statement.executeUpdate())
            }
        }

        val scenarios = http.get("/api/runs/$runId").body.path("scenarios")
        val positions = http.get("/api/runs/$runId/positions").body

        val opened = scenarios.items().filter { !it.path("position").isNull }
        assertEquals(5, opened.size)
        opened.forEach { scenario ->
            assertEquals("OPEN", scenario.path("position").path("state").asString())
            assertTrue(scenario.path("position").path("close").isNull)
        }
        assertEquals("HORIZON_REACHED", scenario(scenarios, DipSample.TAKE_PROFIT).path("exitUnavailableReason").asString())
        assertEquals(4, positions.count { it.path("exitUnavailableReason").asString() == "HORIZON_REACHED" })
    }

    @Test
    fun `a rejected scenario carries its reason and no fill or position`() {
        val runId = startRun(variant(json, "rejected") { false }, "rejected.json")

        val scenarios = http.get("/api/runs/$runId").body.path("scenarios")
        val orders = http.get("/api/runs/$runId/orders").body

        assertEquals(10, scenarios.size())
        scenarios.forEach { scenario ->
            assertEquals("REJECTED", scenario.path("status").asString())
            assertTrue(scenario.path("rejectionReason").asString().isNotBlank())
            assertTrue(scenario.path("fill").isNull)
            assertTrue(scenario.path("position").isNull)
        }
        assertTrue(orders.all { it.path("status").asString() == "REJECTED" && it.path("fill").isNull })
    }

    @Test
    fun `datasets list newest first and observations filter by pair`() {
        val dataset = upload(variant(json, "listing"), "listing.json").path("dataset")
        val id = dataset.path("id").asString()
        val pair = dataset.path("pairs").first()
        val pairPath = pair.path("base").asString() + "/" + pair.path("quote").asString()

        val page = http.get("/api/datasets?page=0&size=1").body
        val found = http.get("/api/datasets/$id").body
        val filtered = http.get("/api/datasets/$id/observations?pair=$pairPath").body
        val all = http.get("/api/datasets/$id/observations").body

        assertEquals(1, page.path("items").size())
        assertEquals(1, page.path("size").asInt())
        assertTrue(page.path("total").asLong() >= 1)
        assertEquals(id, page.path("items").first().path("id").asString())
        assertEquals(31, found.path("observationCount").asInt())
        assertEquals(1000, found.path("firstSlot").asLong())
        assertEquals(31, all.size())
        assertEquals(8, filtered.size())
        assertTrue(filtered.all { it.path("pair") == pair })
        assertTrue(filtered.all { it.path("price").isString })
        assertEquals(filtered.items().map { it.path("slot").asLong() }.sorted(), filtered.items().map { it.path("slot").asLong() })
    }

    @Test
    fun `bad paging and pair parameters are invalid requests`() {
        val id = upload(variant(json, "params"), "params.json").path("dataset").path("id").asString()

        assertError(400, "INVALID_REQUEST", http.get("/api/datasets?page=-1"))
        assertError(400, "INVALID_REQUEST", http.get("/api/runs?size=-1"))
        assertError(400, "INVALID_REQUEST", http.get("/api/datasets?size=0"))
        assertError(400, "INVALID_REQUEST", http.get("/api/runs?page=abc"))
        val badPair = http.get("/api/datasets/$id/observations?pair=not-a-pair")
        assertError(400, "INVALID_REQUEST", badPair)
        assertTrue(badPair.body.path("fields").has("pair"))
    }

    /** A run list is cut five seconds behind the clock, so a run this test just started is listed once that has passed. */
    private fun listedRuns(datasetId: String): ConsoleReply {
        Thread.sleep(RunSearchConsoleService.SNAPSHOT_SETTLE_TIME.plusMillis(250))
        return http.get("/api/runs?datasetId=$datasetId")
    }

    @Test
    fun `runs page by dataset`() {
        val content = variant(json, "run-list")
        val runId = startRun(content, "run-list.json")
        val datasetId = upload(content, "run-list.json").path("dataset").path("id").asString()

        val page = listedRuns(datasetId).body

        assertEquals(1, page.path("total").asLong())
        assertEquals(runId, page.path("items").first().path("id").asString())
        assertDecimal(DipSample.TOTAL_PNL, page.path("items").first().path("realizedPnl"))
    }

    @Test
    fun `deleting a dataset removes it from the catalog and keeps its runs`() {
        val content = variant(json, "delete")
        val runId = startRun(content, "delete.json")
        val datasetId = upload(content, "delete.json").path("dataset").path("id").asString()

        val deleted = http.delete("/api/datasets/$datasetId")

        assertEquals(204, deleted.status, deleted.raw)
        assertError(404, "DATASET_NOT_FOUND", http.get("/api/datasets/$datasetId"))
        assertError(404, "DATASET_NOT_FOUND", http.delete("/api/datasets/$datasetId"))
        assertEquals(runId, listedRuns(datasetId).body.path("items").first().path("id").asString())
        assertEquals(200, http.get("/api/runs/$runId").status)
    }

    @Test
    fun `a dataset-referenced run reads like a copy run of its dataset, which then cannot be deleted`() {
        val content = variant(json, "reference")
        val copyRunId = startRun(content, "reference.json")
        val datasetId = upload(content, "reference.json").path("dataset").path("id").asString()
        val referenceRunId = runs.start(datasetId, REFERENCE_CONFIG, RunStorage.DATASET_REFERENCE).run.id
        val pair = DipSample.pair(DipSample.TAKE_PROFIT).let { "${it.base.value}/${it.quote.value}" }

        assertEquals(0, count("select count(*) from market_observations where run_id = ?", referenceRunId))
        assertEquals("COPY", http.get("/api/runs/$copyRunId").body.path("run").path("storage").asString())
        assertEquals("DATASET_REFERENCE", http.get("/api/runs/$referenceRunId").body.path("run").path("storage").asString())
        assertEquals("DATASET_REFERENCE",
            listedRuns(datasetId).body.path("items").items().single { it.path("id").asString() == referenceRunId }
                .path("storage").asString())
        val copyObservations = http.get("/api/runs/$copyRunId/observations")
        assertEquals(200, copyObservations.status, copyObservations.raw)
        assertEquals(31, copyObservations.body.size())
        assertEquals(copyObservations.body, http.get("/api/runs/$referenceRunId/observations").body)
        assertEquals(http.get("/api/runs/$copyRunId/events").body, http.get("/api/runs/$referenceRunId/events").body)
        val copyChart = http.get("/api/runs/$copyRunId/chart?pair=$pair").body
        val referenceChart = http.get("/api/runs/$referenceRunId/chart?pair=$pair").body
        listOf("extent", "candles", "ticks", "coverage", "millisPerSlot").forEach { field ->
            assertEquals(copyChart.path(field), referenceChart.path(field), field)
        }

        val refused = http.delete("/api/datasets/$datasetId")

        assertError(409, "DATASET_IN_USE", refused)
        assertTrue(refused.body.path("message").asString().contains("referenceRuns=1"), refused.raw)
        assertEquals(200, http.get("/api/datasets/$datasetId").status)
        assertEquals(copyObservations.body, http.get("/api/runs/$referenceRunId/observations").body)
    }

    @Test
    fun `config defaults are the mvp values with their allowed ranges`() {
        val defaults = http.get("/api/config/defaults").body

        assertDecimal("0.100000000000", defaults.path("defaults").path("notional"))
        assertEquals(1, defaults.path("defaults").path("latencySlots").asLong())
        assertDecimal("0.001000000000", defaults.path("defaults").path("transactionCostSol"))
        assertTrue(defaults.path("defaults").path("feeBps").isMissingNode)
        assertTrue(defaults.path("limits").path("slippageBps").isMissingNode)
        assertEquals(listOf(1500, 3000, 1500), listOf("dipBps", "takeProfitBps", "stopLossBps").map { defaults.path("defaults").path(it).asInt() })
        assertEquals(listOf("15", "30", "15"),
            listOf("dipPercent", "takeProfitPercent", "stopLossPercent").map { defaults.path("defaults").path(it).asString() })
        listOf("dipPercent", "takeProfitPercent", "stopLossPercent").forEach { field ->
            assertEquals(listOf("0.01", "99.99"), listOf("min", "max").map { defaults.path("limits").path(field).path(it).asString() }, field)
        }
        assertDecimal("10000.000000000000", defaults.path("defaults").path("minMarketCapUsd"))
        assertEquals(4500, defaults.path("defaults").path("horizonSlots").asLong())
        assertEquals("dip-entry", defaults.path("defaults").path("strategyName").asString())
        assertEquals(listOf(1L, 150L), listOf("min", "max").map { defaults.path("limits").path("latencySlots").path(it).asLong() })
        assertEquals(listOf("0", "0.1"), listOf("min", "max").map { defaults.path("limits").path("transactionCostSol").path(it).asString() })
        assertEquals(12, defaults.path("limits").path("transactionCostScale").asInt())
        assertEquals(1, defaults.path("limits").path("dipBps").path("min").asLong())
        assertEquals(4500, defaults.path("limits").path("horizonSlots").path("max").asLong())
        assertEquals(1000000000, defaults.path("limits").path("minMarketCapUsd").path("max").asLong())
        assertEquals(9, defaults.path("limits").path("notionalScale").asInt())
        assertEquals(35, defaults.path("limits").path("notionalPrecision").asInt())
        assertEquals("TRADE_AVERAGE", defaults.path("defaults").path("priceMeasure").asString())
        assertTrue(defaults.path("defaults").path("followWalletSells").isBoolean)
        assertFalse(defaults.path("defaults").path("followWalletSells").asBoolean())
        assertEquals(listOf("TRADE_AVERAGE", "POST_TRADE"), defaults.path("limits").path("priceMeasure").items().map { it.asString() })
        assertTrue(defaults.path("defaults").path("minSignalSol").isNull)
        assertEquals(listOf("0.000000001", "1000"), listOf("min", "max").map { defaults.path("limits").path("minSignalSol").path(it).asString() })
        assertEquals(9, defaults.path("limits").path("minSignalSolScale").asInt())
        assertEquals("WALLET_BUY", defaults.path("defaults").path("referencePoint").asString())
        assertEquals(listOf("WALLET_BUY", "BUY_SLOT_CLOSE"), defaults.path("limits").path("referencePoint").items().map { it.asString() })
    }

    @Test
    fun `the dashboard reports health, runs and rejection counts`() {
        startRun(variant(json, "dashboard"), "dashboard.json")

        val dashboard = http.get("/api/dashboard")

        assertEquals(200, dashboard.status)
        assertEquals("UP", dashboard.body.path("health").path("status").asString())
        assertEquals("UP", dashboard.body.path("health").path("database").asString())
        assertTrue(dashboard.body.path("runs").path("total").asLong() >= 1)
        assertTrue(dashboard.body.path("runs").path("recent").all { it.path("realizedPnl").isString })
        assertTrue(dashboard.body.path("runs").path("last24h").asLong() >= 1)
        listOf("scenarios" to listOf("filled", "rejected"), "positions" to listOf("open", "closed")).forEach { (group, fields) ->
            fields.forEach { assertTrue(dashboard.body.path(group).path(it).isNumber, "$group.$it") }
        }
        assertTrue(dashboard.body.path("scenarios").path("filled").asLong() >= 5)
        val pnl = dashboard.body.path("realizedPnlByQuoteMint").items()
        assertTrue(pnl.isNotEmpty())
        assertTrue(pnl.all { it.path("quoteMint").isString && it.path("realizedPnl").isString }, pnl.toString())
        assertEquals(pnl.map { it.path("quoteMint").asString() }.sorted(), pnl.map { it.path("quoteMint").asString() })
        assertEquals(RejectionReason.ENTRY.size, dashboard.body.path("rejectionsByReason").size())
        assertTrue(dashboard.body.path("gauges").path("heapUsedBytes").asLong() > 0)
    }

    private fun upload(content: String, fileName: String): JsonNode {
        val reply = http.upload(content.toByteArray(), fileName)
        assertTrue(reply.status == 200 || reply.status == 201, "upload failed status=${reply.status} body=${reply.raw}")
        return reply.body
    }

    private fun startRun(content: String, fileName: String): String {
        val datasetId = upload(content, fileName).path("dataset").path("id").asString()
        val started = http.post("/api/runs", """{"datasetId":"$datasetId"}""")
        assertEquals(201, started.status, started.raw)
        return started.body.path("run").path("id").asString()
    }

    private fun JsonNode.items(): List<JsonNode> = (this as Iterable<JsonNode>).toList()

    private fun scenario(scenarios: JsonNode, cycle: Int): JsonNode =
        scenarios.items().single { it.path("pair").path("base").asString() == DipSample.mint(cycle).value }

    /** Exact as a number; the JSON keeps the stored scale, which these checks do not pin. */
    private fun assertSameDecimal(expected: String, node: JsonNode) {
        assertTrue(node.isString, "expected a JSON string but was $node")
        assertEquals(0, BigDecimal(expected).compareTo(BigDecimal(node.asString())), node.asString())
    }

    private fun assertDecimal(expected: String, node: JsonNode) {
        assertTrue(node.isString, "expected a JSON string but was $node")
        assertEquals(expected, node.asString())
    }

    private fun assertError(status: Int, code: String, reply: ConsoleReply) {
        assertEquals(status, reply.status, reply.raw)
        assertEquals(code, reply.body.path("code").asString(), reply.raw)
        assertTrue(reply.body.path("message").asString().isNotBlank(), reply.raw)
        assertTrue(reply.body.path("fields").isObject, reply.raw)
    }

    private fun counter(name: String, outcome: String): Double =
        meterRegistry.find(name).tag(ConsoleMetrics.OUTCOME, outcome).counter()?.count() ?: 0.0

    private fun count(sql: String, vararg parameters: String): Int = dataSource.connection.use { connection ->
        connection.prepareStatement(sql).use { statement ->
            parameters.forEachIndexed { index, value -> statement.setString(index + 1, value) }
            statement.executeQuery().use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }
    }

    private companion object {
        val REFERENCE_CONFIG: SimulationConfig =
            SimulationConfig.of(BigDecimal("0.1"), 2, 1500, 3000, 1500, BigDecimal("10000"), 4500, 1, BigDecimal("0.0013"))
    }
}
