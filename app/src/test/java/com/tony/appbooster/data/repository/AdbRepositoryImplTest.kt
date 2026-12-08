package com.tony.appbooster.data.repository

import com.tony.appbooster.data.local.optimization.OptimizationStepDao
import com.tony.appbooster.data.local.optimization.OptimizationStepEntity
import com.tony.appbooster.data.local.optimization.OptimizationStepStatus
import com.tony.appbooster.data.util.CompilationInfoResolver
import com.tony.appbooster.data.util.OptimizationLogger
import com.tony.appbooster.data.util.PackageListQueryService
import com.tony.appbooster.domain.client.AdbShellDataSource
import com.tony.appbooster.domain.model.common.AppCompilationInfo
import com.tony.appbooster.domain.model.common.LogEntryType
import com.tony.appbooster.domain.model.common.OptimizationResult
import com.tony.appbooster.domain.model.common.Resource
import com.tony.appbooster.domain.model.common.ShellCommandResult
import com.tony.appbooster.domain.model.common.ShellCommandSpec
import com.tony.appbooster.domain.model.common.ShellConnectionException
import com.tony.appbooster.domain.model.device.DeviceGuardSnapshot
import com.tony.appbooster.domain.model.device.StandbyBucket
import com.tony.appbooster.domain.model.device.StandbyBucketSnapshot
import com.tony.appbooster.domain.model.device.ThermalStatusSnapshot
import com.tony.appbooster.domain.model.settings.AppOptimizationType
import com.tony.appbooster.domain.model.telemetry.OptimizationRunStatus
import com.tony.appbooster.domain.model.telemetry.OptimizationRunTelemetry
import com.tony.appbooster.domain.repository.DeviceGuardRepository
import com.tony.appbooster.domain.repository.SettingsRepository
import com.tony.appbooster.domain.repository.OptimizationTelemetryRepository
import com.tony.appbooster.domain.service.ProcessExitHistory
import com.tony.appbooster.domain.service.ProcessExitRecord
import com.tony.appbooster.domain.service.StorageCapacityProvider
import com.tony.appbooster.domain.service.TelemetryExporter
import com.tony.appbooster.domain.model.telemetry.StorageSnapshot
import io.mockk.coJustRun
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [AdbRepositoryImpl] optimization command execution.
 */
class AdbRepositoryImplTest {

    private lateinit var shellDataSource: AdbShellDataSource
    private lateinit var logger: OptimizationLogger
    private lateinit var packageQuery: PackageListQueryService
    private lateinit var compilationResolver: CompilationInfoResolver
    private lateinit var optimizationStepDao: OptimizationStepDao
    private lateinit var deviceGuardRepository: DeviceGuardRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var telemetryRepository: OptimizationTelemetryRepository
    private lateinit var storageCapacityProvider: StorageCapacityProvider
    private lateinit var telemetryExporter: TelemetryExporter
    private lateinit var repository: AdbRepositoryImpl

    @Before
    fun setUp() {
        shellDataSource = mockk()
        logger = OptimizationLogger()
        packageQuery = mockk()
        compilationResolver = mockk(relaxed = true)
        optimizationStepDao = mockk(relaxed = true)
        deviceGuardRepository = mockk()
        settingsRepository = mockk()
        telemetryRepository = mockk(relaxed = true)
        storageCapacityProvider = mockk()
        telemetryExporter = mockk(relaxed = true)
        every { storageCapacityProvider.snapshot() } returns allowedStorageSnapshot()
        coEvery {
            deviceGuardRepository.getDeviceGuardSnapshot()
        } returns Resource.Success(allowedDeviceGuardSnapshot())
        coEvery { settingsRepository.getHeavyAppPackages() } returns Resource.Success(emptySet())
        repository = createRepository()
    }

    private fun createRepository(
        processExitHistory: ProcessExitHistory = ProcessExitHistory.Unavailable
    ) = AdbRepositoryImpl(
        shellDataSource = shellDataSource,
        logger = logger,
        packageQuery = packageQuery,
        compilationResolver = compilationResolver,
        optimizationStepDao = optimizationStepDao,
        deviceGuardRepository = deviceGuardRepository,
        settingsRepository = settingsRepository,
        telemetryRepository = telemetryRepository,
        storageCapacityProvider = storageCapacityProvider,
        telemetryExporter = telemetryExporter,
        processExitHistory = processExitHistory
    )

    @Test
    fun `analysis initializer failure exposes cause and resets scan state`() = runTest {
        val pkg = "com.example.first"
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(pkg)
        coEvery { compilationResolver.queryPackageCompilationInfo(pkg, "speed-profile") } throws
            ExceptionInInitializerError(IllegalArgumentException("Invalid ART pattern"))

        val result = repository.analyzeOptimizationStatus(AppOptimizationType.SPEED_PROFILE)

        assertTrue(result is Resource.Error)
        assertFalse(repository.optimizationAnalysis.value.isScanning)
        assertFalse(repository.optimizationAnalysis.value.hasScanned)
        val detail = repository.logEntries.value.last { it.type == LogEntryType.ERROR }.detail.orEmpty()
        assertTrue(detail.contains("ExceptionInInitializerError"))
        assertTrue(detail.contains("Invalid ART pattern"))
    }

    @Test
    fun `optimization rechecks app updated after an earlier analysis`() = runTest {
        val pkg = "com.example.updated"
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(pkg)
        coEvery { optimizationStepDao.findLatestResumableRunId("FULL_DEX2OAT_SPEED", false) } returns null
        coEvery { optimizationStepDao.findStableAdjustedOutcome(any(), any(), any(), any(), any(), any()) } returns null
        coEvery { compilationResolver.queryPackageCompilationInfo(pkg, "speed") } returns
            compilationInfo(pkg, compilerFilter = "speed", needsOptimization = false)
        assertTrue(repository.analyzeOptimizationStatus(AppOptimizationType.FULL_DEX2OAT_SPEED) is Resource.Success)

        coEvery { compilationResolver.queryPackageCompilationInfo(pkg, "speed") } returns
            compilationInfo(pkg, compilerFilter = "verify", needsOptimization = true)
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns
            listOf(optimizationStep(id = 91L, runId = 901L, stepIndex = 0, packageName = pkg))
        coEvery { shellDataSource.executeCommandDetailed(match { it is ShellCommandSpec.PackageCompile }) } returns
            Result.success(ShellCommandResult(0, "Success", ""))
        stubPackageDump(pkg, "speed")

        assertTrue(repository.executeOptimizationCommand(AppOptimizationType.FULL_DEX2OAT_SPEED, false) is Resource.Success)
        assertEquals(1, repository.optimizationProgress.value.optimizedSucceededCount)
    }

    @Test
    fun `full compile verifies every verbose container before unrelated dump state`() = runTest {
        val pkg = "com.example.multidex"
        val step = optimizationStep(id = 90L, runId = 900L, stepIndex = 0, packageName = pkg)
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(pkg)
        coEvery { optimizationStepDao.findLatestResumableRunId("ADVANCED_FULL_COMPILE", true) } returns null
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(step)
        coEvery { compilationResolver.queryPackageCompilationInfo(pkg, "speed") } returns
            compilationInfo(pkg, compilerFilter = "verify")
        coEvery { shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageCompileHelp) } returns
            Result.success(ShellCommandResult(0, ONE_UI_85_PACKAGE_HELP, ""))
        coEvery { shellDataSource.executeCommandDetailed(match { it is ShellCommandSpec.PackageCompile }) } returns
            Result.success(ShellCommandResult(0, """
                [$pkg]
                DexContainerFileDexoptResult{actualCompilerFilter=speed, status=PERFORMED, sizeBytes=100, sizeBeforeBytes=50}
                DexContainerFileDexoptResult{actualCompilerFilter=verify, status=PERFORMED, sizeBytes=20, sizeBeforeBytes=10}
                Final Status: PERFORMED
            """.trimIndent(), ""))
        stubPackageDump(pkg, "speed")

        val result = repository.executeOptimizationCommand(AppOptimizationType.ADVANCED_FULL_COMPILE, true)

        assertTrue(result is Resource.Success)
        assertEquals(0, repository.optimizationProgress.value.optimizedSucceededCount)
        assertEquals(1, repository.optimizationProgress.value.osAdjustedFilterCount)
        assertEquals(OptimizationResult.CompletedWithIssues, repository.optimizationProgress.value.result)
    }

    @Test
    fun `ART failed with exit zero is counted as failure instead of verified success`() = runTest {
        assertArtStatusIsRecordedAsFailure("FAILED")
    }

    @Test
    fun `ART cancelled with exit zero is counted as failure instead of verified success`() = runTest {
        assertArtStatusIsRecordedAsFailure("CANCELLED")
    }

    @Test
    fun `ART canceled with exit zero is counted as failure instead of verified success`() = runTest {
        assertArtStatusIsRecordedAsFailure("CANCELED")
    }

    private suspend fun assertArtStatusIsRecordedAsFailure(status: String) {
        val pkg = "com.example.artfailure"
        val step = optimizationStep(id = 92L, runId = 902L, stepIndex = 0, packageName = pkg)
        val output = """
            [$pkg]
            DexContainerFileDexoptResult{actualCompilerFilter=speed, status=$status}
            Final Status: $status
        """.trimIndent()
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(pkg)
        coEvery { optimizationStepDao.findLatestResumableRunId("ADVANCED_FULL_COMPILE", true) } returns null
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(step)
        coEvery { compilationResolver.queryPackageCompilationInfo(pkg, "speed") } returns
            compilationInfo(pkg, compilerFilter = "verify")
        coEvery { shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageCompileHelp) } returns
            Result.success(ShellCommandResult(0, ONE_UI_85_PACKAGE_HELP, ""))
        coEvery { shellDataSource.executeCommandDetailed(match { it is ShellCommandSpec.PackageCompile }) } returns
            Result.success(ShellCommandResult(0, output, ""))

        val result = repository.executeOptimizationCommand(AppOptimizationType.ADVANCED_FULL_COMPILE, true)

        assertTrue(result is Resource.Success)
        assertEquals(0, repository.optimizationProgress.value.optimizedSucceededCount)
        assertEquals(1, repository.optimizationProgress.value.failedOrRefusedCount)
        assertEquals(1, repository.optimizationProgress.value.processedCount)
        assertEquals(OptimizationResult.CompletedWithIssues, repository.optimizationProgress.value.result)
        coVerify(exactly = 1) {
            optimizationStepDao.markFailed(step.id, 0, output, match { it.contains(status) }, any())
        }
        verify(exactly = 0) { compilationResolver.markOptimized(pkg) }
    }

    @Test
    fun `given compile command fails for one package when optimizing then continues and completes remaining packages`() = runTest {
        val goodPackage = "com.example.good"
        val failingPackage = "com.example.bad"
        val runId = 42L
        val goodStep = optimizationStep(
            id = 1L,
            runId = runId,
            stepIndex = 0,
            packageName = goodPackage
        )
        val failingStep = optimizationStep(
            id = 2L,
            runId = runId,
            stepIndex = 1,
            packageName = failingPackage
        )
        val goodCommand = ShellCommandSpec.PackageCompile(
            packageName = goodPackage,
            mode = "speed-profile",
            force = true
        )
        val failingCommand = ShellCommandSpec.PackageCompile(
            packageName = failingPackage,
            mode = "speed-profile",
            force = true
        )
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(goodPackage, failingPackage)
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coJustRun { optimizationStepDao.insertAll(any()) }
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(goodStep, failingStep)
        coJustRun { optimizationStepDao.markRunning(goodStep.id, "verify", any()) }
        coJustRun { optimizationStepDao.markRunning(failingStep.id, "verify", any()) }
        coJustRun {
            optimizationStepDao.markSucceeded(
                id = goodStep.id,
                afterFilter = "speed-profile",
                exitCode = 0,
                stdout = "Success",
                stderr = "",
                updatedAtMs = any()
            )
        }
        coJustRun {
            optimizationStepDao.markFailed(
                id = failingStep.id,
                exitCode = 1,
                stdout = "",
                stderr = "Package not found",
                updatedAtMs = any()
            )
        }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(goodPackage, "speed-profile")
        } returnsMany listOf(
            compilationInfo(goodPackage, compilerFilter = "verify"),
            compilationInfo(goodPackage, compilerFilter = "speed-profile", needsOptimization = false)
        )
        coEvery {
            compilationResolver.queryPackageCompilationInfo(failingPackage, "speed-profile")
        } returns compilationInfo(failingPackage, compilerFilter = "verify")
        coEvery {
            shellDataSource.executeCommandDetailed(goodCommand)
        } returns Result.success(ShellCommandResult(exitCode = 0, stdout = "Success", stderr = ""))
        stubPackageDump(goodPackage, "speed-profile")
        coEvery {
            shellDataSource.executeCommandDetailed(failingCommand)
        } returns Result.success(ShellCommandResult(exitCode = 1, stdout = "", stderr = "Package not found"))

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.SPEED_PROFILE,
            forceOptimize = true
        )

        // A single package failing to compile (e.g. a Knox/OEM-protected system
        // package) must not abort the whole run: every other package should
        // still be located and processed. The failed package must be counted
        // separately, never as optimized, and the run must finish as
        // CompletedWithIssues rather than a clean Completed.
        assertTrue(result is Resource.Success)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.CompletedWithIssues)
        assertEquals(2, repository.optimizationProgress.value.processedCount)
        assertEquals(1, repository.optimizationProgress.value.optimizedSucceededCount)
        assertEquals(1, repository.optimizationProgress.value.failedOrRefusedCount)
        assertEquals(0, repository.optimizationProgress.value.unverifiedCount)
        assertTrue(repository.logEntries.value.any { entry ->
            entry.type == LogEntryType.ERROR && entry.packageName == failingPackage
        })
        verify(exactly = 1) { compilationResolver.markOptimized(goodPackage) }
        verify(exactly = 0) { compilationResolver.markOptimized(failingPackage) }
        coVerify(exactly = 1) {
            compilationResolver.queryPackageCompilationInfo(goodPackage, "speed-profile")
        }
        coVerify(exactly = 1) {
            shellDataSource.executeCommandDetailed(goodCommand)
        }
        coVerify(exactly = 1) {
            shellDataSource.executeCommandDetailed(failingCommand)
        }
        coVerify(exactly = 1) {
            optimizationStepDao.markFailed(
                id = failingStep.id,
                exitCode = 1,
                stdout = "",
                stderr = "Package not found",
                updatedAtMs = any()
            )
        }
    }

    @Test
    fun `given resumable run exists when optimization starts then skips completed steps and resumes pending work`() = runTest {
        useKnownResumeRuntime()
        val completedPackage = "com.example.done"
        val pendingPackage = "com.example.pending"
        val runId = 77L
        val completedStep = optimizationStep(
            id = 10L,
            runId = runId,
            stepIndex = 0,
            packageName = completedPackage,
            status = OptimizationStepStatus.SUCCEEDED
        ).withResumeIdentity(123L)
        val pendingStep = optimizationStep(
            id = 11L,
            runId = runId,
            stepIndex = 1,
            packageName = pendingPackage
        ).withResumeIdentity()
        val pendingCommand = ShellCommandSpec.PackageCompile(
            packageName = pendingPackage,
            mode = "speed-profile",
            force = true
        )

        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns runId
        coEvery { optimizationStepDao.getStepsForRun(runId) } returns listOf(completedStep, pendingStep)
        coEvery { optimizationStepDao.prepareResumedRun(runId, any()) } returns listOf(completedStep, pendingStep)
        coEvery { telemetryRepository.getRun(runId) } returns null
        coEvery { compilationResolver.queryPackageCompilationInfo(completedPackage, "speed-profile") } returns
            compilationInfo(completedPackage, "speed-profile", needsOptimization = false)
                .copy(lastUpdateTimeMs = 123L)
        coJustRun { optimizationStepDao.markRunning(pendingStep.id, "verify", any()) }
        coJustRun {
            optimizationStepDao.markSucceeded(
                id = pendingStep.id,
                afterFilter = "speed-profile",
                exitCode = 0,
                stdout = "Success",
                stderr = "",
                updatedAtMs = any()
            )
        }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(pendingPackage, "speed-profile")
        } returnsMany listOf(
            compilationInfo(pendingPackage, compilerFilter = "verify"),
            compilationInfo(pendingPackage, compilerFilter = "speed-profile", needsOptimization = false)
        )
        coEvery {
            shellDataSource.executeCommandDetailed(pendingCommand)
        } returns Result.success(ShellCommandResult(exitCode = 0, stdout = "Success", stderr = ""))
        stubPackageDump(pendingPackage, "speed-profile")

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.SPEED_PROFILE,
            forceOptimize = true
        )

        assertTrue(result is Resource.Success)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Completed)
        assertEquals(2, repository.optimizationProgress.value.processedCount)
        assertEquals(1f, repository.optimizationProgress.value.progress)
        coVerify(exactly = 0) { packageQuery.queryInstalledPackages() }
        coVerify(exactly = 0) {
            shellDataSource.executeCommandDetailed(match {
                it is ShellCommandSpec.PackageCompile && it.packageName == completedPackage
            })
        }
        coVerify(exactly = 1) {
            shellDataSource.executeCommandDetailed(pendingCommand)
        }
    }

    @Test
    fun `given resumable run has terminal issues when optimization resumes then preserves counts and runs only pending work`() = runTest {
        useKnownResumeRuntime()
        val succeededPackage = "com.example.succeeded"
        val failedPackage = "com.example.failed"
        val unverifiedPackage = "com.example.unverified"
        val pendingPackage = "com.example.pending"
        val runId = 78L
        val steps = listOf(
            optimizationStep(
                id = 20L,
                runId = runId,
                stepIndex = 0,
                packageName = succeededPackage,
                status = OptimizationStepStatus.SUCCEEDED
            ),
            optimizationStep(
                id = 21L,
                runId = runId,
                stepIndex = 1,
                packageName = failedPackage,
                status = OptimizationStepStatus.FAILED
            ),
            optimizationStep(
                id = 22L,
                runId = runId,
                stepIndex = 2,
                packageName = unverifiedPackage,
                status = OptimizationStepStatus.UNVERIFIED
            ),
            optimizationStep(
                id = 23L,
                runId = runId,
                stepIndex = 3,
                packageName = pendingPackage
            )
        ).map { step ->
            step.withResumeIdentity(if (step.status == OptimizationStepStatus.PENDING) null else 123L)
        }
        val pendingCommand = ShellCommandSpec.PackageCompile(
            packageName = pendingPackage,
            mode = "speed-profile",
            force = true
        )

        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns runId
        coEvery { optimizationStepDao.getStepsForRun(runId) } returns steps
        coEvery { optimizationStepDao.prepareResumedRun(runId, any()) } returns steps
        coEvery { telemetryRepository.getRun(runId) } returns null
        listOf(succeededPackage, failedPackage, unverifiedPackage).forEach { packageName ->
            coEvery { compilationResolver.queryPackageCompilationInfo(packageName, "speed-profile") } returns
                compilationInfo(packageName, "verify").copy(lastUpdateTimeMs = 123L)
        }
        coJustRun { optimizationStepDao.markRunning(steps.last().id, "verify", any()) }
        coJustRun {
            optimizationStepDao.markSucceeded(
                id = steps.last().id,
                afterFilter = "speed-profile",
                exitCode = 0,
                stdout = "Success",
                stderr = "",
                updatedAtMs = any()
            )
        }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(pendingPackage, "speed-profile")
        } returnsMany listOf(
            compilationInfo(pendingPackage, compilerFilter = "verify"),
            compilationInfo(pendingPackage, compilerFilter = "speed-profile", needsOptimization = false)
        )
        coEvery {
            shellDataSource.executeCommandDetailed(pendingCommand)
        } returns Result.success(ShellCommandResult(exitCode = 0, stdout = "Success", stderr = ""))
        stubPackageDump(pendingPackage, "speed-profile")

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.SPEED_PROFILE,
            forceOptimize = true
        )

        assertTrue(result is Resource.Success)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.CompletedWithIssues)
        assertEquals(4, repository.optimizationProgress.value.processedCount)
        assertEquals(2, repository.optimizationProgress.value.optimizedSucceededCount)
        assertEquals(1, repository.optimizationProgress.value.failedOrRefusedCount)
        assertEquals(1, repository.optimizationProgress.value.unverifiedCount)
        assertEquals(1f, repository.optimizationProgress.value.progress)
        coVerify(exactly = 0) { packageQuery.queryInstalledPackages() }
        listOf(succeededPackage, failedPackage, unverifiedPackage).forEach { packageName ->
            coVerify(exactly = 0) {
                shellDataSource.executeCommandDetailed(match {
                    it is ShellCommandSpec.PackageCompile && it.packageName == packageName
                })
            }
        }
        coVerify(exactly = 1) { shellDataSource.executeCommandDetailed(pendingCommand) }
    }

    @Test
    fun `given resume has analysis skips without package identities then rebuilds without stale counts`() = runTest {
        useKnownResumeRuntime()
        val pendingPackage = "com.example.pending"
        val runId = 79L
        val pendingStep = optimizationStep(
            id = 24L,
            runId = runId,
            stepIndex = 0,
            packageName = pendingPackage,
            skippedCount = 10
        ).withResumeIdentity()
        val freshStepId = 25L
        val pendingCommand = ShellCommandSpec.PackageCompile(
            packageName = pendingPackage,
            mode = "speed-profile",
            force = true
        )
        val persistedRun = OptimizationRunTelemetry(
            runId = runId,
            modeKey = "SPEED_PROFILE",
            requestedCompilerFilter = "speed-profile",
            fullDexoptScope = false,
            forceOptimize = true,
            status = OptimizationRunStatus.PAUSED,
            startedAtMs = 1L,
            totalTargetedCount = 11,
            alreadyOptimizedCount = 5,
            unverifiedCount = 2,
            osAdjustedFilterCount = 2,
            skippedNotApplicableCount = 3,
            storageBefore = allowedStorageSnapshot(),
            appVersionName = "test",
            appVersionCode = 1L,
            deviceManufacturer = "samsung",
            deviceModel = "test",
            sdkInt = 36,
            buildFingerprint = "resume-build",
            artModuleVersion = "resume-art"
        )

        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns runId
        coEvery { optimizationStepDao.getStepsForRun(runId) } returns listOf(pendingStep)
        coEvery { optimizationStepDao.getStepsForRun(match { it != runId }) } answers {
            listOf(pendingStep.copy(id = freshStepId, runId = firstArg(), skippedCount = 0))
        }
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(pendingPackage)
        coEvery { telemetryRepository.getRun(runId) } returns persistedRun
        coJustRun { optimizationStepDao.markRunning(freshStepId, "verify", any()) }
        coJustRun {
            optimizationStepDao.markSucceeded(
                id = freshStepId,
                afterFilter = "speed-profile",
                exitCode = 0,
                stdout = "Success",
                stderr = "",
                updatedAtMs = any()
            )
        }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(pendingPackage, "speed-profile")
        } returnsMany listOf(
            compilationInfo(pendingPackage, compilerFilter = "verify"),
            compilationInfo(pendingPackage, compilerFilter = "speed-profile", needsOptimization = false)
        )
        coEvery { shellDataSource.executeCommandDetailed(pendingCommand) } returns
            Result.success(ShellCommandResult(exitCode = 0, stdout = "Success", stderr = ""))
        stubPackageDump(pendingPackage, "speed-profile")

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.SPEED_PROFILE,
            forceOptimize = true
        )

        assertTrue(result is Resource.Success)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Completed)
        assertTrue(repository.optimizationProgress.value.runId != runId)
        assertEquals(1, repository.optimizationProgress.value.optimizedSucceededCount)
        assertEquals(0, repository.optimizationProgress.value.osAdjustedFilterCount)
        assertEquals(0, repository.optimizationProgress.value.skippedNotApplicableCount)
        assertEquals(0, repository.optimizationProgress.value.unverifiedCount)
        coVerify(exactly = 0) { optimizationStepDao.prepareResumedRun(runId, any()) }
        coVerify(exactly = 1) { packageQuery.queryInstalledPackages() }
    }

    @Test
    fun `given battery is below guard when optimization starts then pauses without compiling`() = runTest {
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coEvery {
            deviceGuardRepository.getDeviceGuardSnapshot()
        } returns Resource.Success(allowedDeviceGuardSnapshot(batteryPercent = 20))

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.SPEED_PROFILE,
            forceOptimize = true
        )

        assertTrue(result is Resource.Error)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Paused)
        coVerify(exactly = 0) { packageQuery.queryInstalledPackages() }
        coVerify(exactly = 0) { shellDataSource.executeCommandDetailed(any()) }
    }

    @Test
    fun `battery falling below guard mid run pauses before the next compile`() = runTest {
        assertGuardPausesAfterFirstCompile(allowedDeviceGuardSnapshot(batteryPercent = 34))
    }

    @Test
    fun `thermal becoming severe mid run pauses before the next compile`() = runTest {
        assertGuardPausesAfterFirstCompile(allowedDeviceGuardSnapshot(thermalStatus = 3))
    }

    @Test
    fun `given storage is below reserve when optimization starts then pauses before compiling`() = runTest {
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        every { storageCapacityProvider.snapshot() } returns StorageSnapshot(
            totalBytes = 128L * 1024L * 1024L * 1024L,
            availableBytes = 4L * 1024L * 1024L * 1024L,
            capturedAtMs = 2L
        )

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.SPEED_PROFILE,
            forceOptimize = true
        )

        assertTrue(result is Resource.Error)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Paused)
        coVerify(exactly = 0) { packageQuery.queryInstalledPackages() }
        coVerify(exactly = 0) { shellDataSource.executeCommandDetailed(any()) }
    }

    @Test
    fun `given full compile mode when optimizing then help fallback is used and command includes full scope`() = runTest {
        val packageName = "com.example.game"
        val step = optimizationStep(id = 21L, runId = 500L, stepIndex = 0, packageName = packageName)
        // One UI 8.5 advertises -v[:LOG_TAGS], so the verbose flag is expected too.
        val expectedCommand = ShellCommandSpec.PackageCompile(
            packageName = packageName,
            mode = "speed",
            force = true,
            full = true,
            verbose = true
        )

        // `cmd package compile --help` fails on One UI 8.5 ("Unknown option: --help");
        // the repository must fall back to `cmd package help`.
        coEvery {
            shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageCompileHelp)
        } returns Result.success(
            ShellCommandResult(exitCode = 1, stdout = "", stderr = "Unknown option: --help")
        )
        coEvery {
            shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageHelp)
        } returns Result.success(
            ShellCommandResult(exitCode = 0, stdout = ONE_UI_85_PACKAGE_HELP, stderr = "")
        )
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(packageName)
        coEvery { optimizationStepDao.findLatestResumableRunId("ADVANCED_FULL_COMPILE", true) } returns null
        coJustRun { optimizationStepDao.insertAll(any()) }
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(step)
        coJustRun { optimizationStepDao.markRunning(any(), any(), any()) }
        coJustRun { optimizationStepDao.markSucceeded(any(), any(), any(), any(), any(), any()) }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(packageName, "speed")
        } returnsMany listOf(
            compilationInfo(packageName, compilerFilter = "verify"),
            compilationInfo(packageName, compilerFilter = "speed", needsOptimization = false)
        )
        coEvery {
            shellDataSource.executeCommandDetailed(expectedCommand)
        } returns Result.success(ShellCommandResult(exitCode = 0, stdout = "Success", stderr = ""))
        stubPackageDump(packageName, "speed")

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.ADVANCED_FULL_COMPILE,
            forceOptimize = true
        )

        assertTrue(result is Resource.Success)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Completed)
        assertEquals(1, repository.optimizationProgress.value.optimizedSucceededCount)
        coVerify(exactly = 1) { shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageHelp) }
        coVerify(exactly = 1) { shellDataSource.executeCommandDetailed(expectedCommand) }
    }

    @Test
    fun `S26 help enables background priority for basic profile optimization and records evidence`() = runTest {
        val packageName = "com.example.s26"
        val step = optimizationStep(id = 25L, runId = 550L, stepIndex = 0, packageName = packageName)
        val help = javaClass.getResource("/s26-package-compile.help")?.readText()
            ?: error("Missing S26 help fixture")
        val command = ShellCommandSpec.PackageCompile(
            packageName, "speed-profile", verbose = true, background = true
        )
        coEvery { shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageCompileHelp) } returns
            Result.success(ShellCommandResult(0, "Success", ""))
        coEvery { shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageHelp) } returns
            Result.success(ShellCommandResult(0, help, ""))
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(packageName)
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(step)
        coEvery { compilationResolver.queryPackageCompilationInfo(packageName, "speed-profile") } returnsMany
            listOf(compilationInfo(packageName, "verify"), compilationInfo(packageName, "speed-profile", false))
        coEvery { shellDataSource.executeCommandDetailed(command) } returns
            Result.success(ShellCommandResult(0, "Success", ""))
        stubPackageDump(packageName, "speed-profile")

        val result = repository.executeOptimizationCommand(AppOptimizationType.SPEED_PROFILE, true)

        assertTrue(result is Resource.Success)
        assertEquals(1, repository.optimizationProgress.value.optimizedSucceededCount)
        coVerify(exactly = 1) {
            telemetryRepository.recordStepStarted(step.id, command.displayCommand, any())
        }
    }

    @Test
    fun `unavailable optional help preserves basic command and successful optimization`() = runTest {
        val packageName = "com.example.legacy"
        val step = optimizationStep(id = 26L, runId = 551L, stepIndex = 0, packageName = packageName)
        val command = ShellCommandSpec.PackageCompile(packageName, "speed-profile")
        coEvery { shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageCompileHelp) } returns
            Result.failure(IllegalStateException("Help not available"))
        coEvery { shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageHelp) } returns
            Result.failure(IllegalStateException("Help not available"))
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(packageName)
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(step)
        coEvery { compilationResolver.queryPackageCompilationInfo(packageName, "speed-profile") } returnsMany
            listOf(compilationInfo(packageName, "verify"), compilationInfo(packageName, "speed-profile", false))
        coEvery { shellDataSource.executeCommandDetailed(command) } returns
            Result.success(ShellCommandResult(0, "Success", ""))
        stubPackageDump(packageName, "speed-profile")

        assertTrue(repository.executeOptimizationCommand(AppOptimizationType.SPEED_PROFILE, true) is Resource.Success)
        assertEquals(1, repository.optimizationProgress.value.optimizedSucceededCount)
        coVerify(exactly = 1) {
            telemetryRepository.recordStepStarted(step.id, command.displayCommand, any())
        }
    }

    @Test
    fun `wrapped cancellation during capability probe stops optimization before compilation`() = runTest {
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coEvery { shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageCompileHelp) } returns
            Result.failure(CancellationException("Probe canceled"))

        var canceled = false
        try {
            repository.executeOptimizationCommand(AppOptimizationType.SPEED_PROFILE, true)
        } catch (_: CancellationException) {
            canceled = true
        }

        assertTrue(canceled)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Canceled)
        coVerify(exactly = 0) {
            shellDataSource.executeCommandDetailed(match { it is ShellCommandSpec.PackageCompile })
        }
    }

    @Test
    fun `given full dex2oat speed mode when optimizing then compiles all eligible packages without full scope`() = runTest {
        val first = "com.example.one"
        val second = "com.example.two"
        val runId = 600L
        val steps = listOf(
            optimizationStep(id = 31L, runId = runId, stepIndex = 0, packageName = first),
            optimizationStep(id = 32L, runId = runId, stepIndex = 1, packageName = second)
        )

        coEvery { packageQuery.queryInstalledPackages() } returns listOf(first, second)
        coEvery { optimizationStepDao.findLatestResumableRunId("FULL_DEX2OAT_SPEED", true) } returns null
        coJustRun { optimizationStepDao.insertAll(any()) }
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns steps
        coJustRun { optimizationStepDao.markRunning(any(), any(), any()) }
        coJustRun { optimizationStepDao.markSucceeded(any(), any(), any(), any(), any(), any()) }
        listOf(first, second).forEach { packageName ->
            coEvery {
                compilationResolver.queryPackageCompilationInfo(packageName, "speed")
            } returnsMany listOf(
                compilationInfo(packageName, compilerFilter = "verify"),
                compilationInfo(packageName, compilerFilter = "speed", needsOptimization = false)
            )
            coEvery {
                shellDataSource.executeCommandDetailed(
                    ShellCommandSpec.PackageCompile(packageName = packageName, mode = "speed", force = true)
                )
            } returns Result.success(ShellCommandResult(exitCode = 0, stdout = "Success", stderr = ""))
            stubPackageDump(packageName, "speed")
        }

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.FULL_DEX2OAT_SPEED,
            forceOptimize = true
        )

        assertTrue(result is Resource.Success)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Completed)
        assertEquals(2, repository.optimizationProgress.value.optimizedSucceededCount)
        // Normal compile scope: no --full, and the target set must not be
        // narrowed to the heavy-apps selection.
        coVerify(exactly = 0) {
            shellDataSource.executeCommandDetailed(match {
                it is ShellCommandSpec.PackageCompile && it.full
            })
        }
        coVerify(exactly = 0) { settingsRepository.getHeavyAppPackages() }
    }

    @Test
    fun `given heavy apps mode when optimizing then compiles only selected packages without full scope`() = runTest {
        val heavyPackage = "com.example.heavygame"
        val otherPackage = "com.example.other"
        val step = optimizationStep(id = 41L, runId = 700L, stepIndex = 0, packageName = heavyPackage)

        coEvery { settingsRepository.getHeavyAppPackages() } returns Resource.Success(setOf(heavyPackage))
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(heavyPackage, otherPackage)
        coEvery { optimizationStepDao.findLatestResumableRunId("HEAVY_APPS_SPEED", true) } returns null
        coJustRun { optimizationStepDao.insertAll(any()) }
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(step)
        coJustRun { optimizationStepDao.markRunning(any(), any(), any()) }
        coJustRun { optimizationStepDao.markSucceeded(any(), any(), any(), any(), any(), any()) }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(heavyPackage, "speed")
        } returnsMany listOf(
            compilationInfo(heavyPackage, compilerFilter = "verify"),
            compilationInfo(heavyPackage, compilerFilter = "speed", needsOptimization = false)
        )
        coEvery {
            shellDataSource.executeCommandDetailed(
                ShellCommandSpec.PackageCompile(packageName = heavyPackage, mode = "speed", force = true)
            )
        } returns Result.success(ShellCommandResult(exitCode = 0, stdout = "Success", stderr = ""))
        stubPackageDump(heavyPackage, "speed")

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.HEAVY_APPS_SPEED,
            forceOptimize = true
        )

        assertTrue(result is Resource.Success)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Completed)
        assertEquals(1, repository.optimizationProgress.value.optimizedSucceededCount)
        coVerify(exactly = 0) {
            shellDataSource.executeCommandDetailed(match {
                it is ShellCommandSpec.PackageCompile && it.packageName == otherPackage
            })
        }
        coVerify(exactly = 0) {
            shellDataSource.executeCommandDetailed(match {
                it is ShellCommandSpec.PackageCompile && it.full
            })
        }
    }

    @Test
    fun `Shizuku loss pauses compilation and leaves remaining packages available to resume`() = runTest {
        val firstPackage = "com.example.disconnected"
        val secondPackage = "com.example.pending"
        val steps = listOf(
            optimizationStep(id = 81L, runId = 800L, stepIndex = 0, packageName = firstPackage),
            optimizationStep(id = 82L, runId = 800L, stepIndex = 1, packageName = secondPackage)
        )
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(firstPackage, secondPackage)
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns steps
        coEvery { compilationResolver.queryPackageCompilationInfo(any(), "speed-profile") } answers {
            compilationInfo(firstArg(), compilerFilter = "verify")
        }
        stubPackageDump(firstPackage, "verify")
        coEvery {
            shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageCompile(firstPackage, "speed-profile"))
        } returns Result.failure(ShellConnectionException("Shizuku service is not running"))

        val result = repository.executeOptimizationCommand(AppOptimizationType.SPEED_PROFILE, true)

        assertTrue(result is Resource.Error)
        val progress = repository.optimizationProgress.value
        assertTrue(progress.result is OptimizationResult.Paused)
        assertFalse(progress.isRunning)
        assertEquals(0, progress.processedCount)
        assertEquals(0, progress.failedOrRefusedCount)
        coVerify(exactly = 0) { optimizationStepDao.markFailed(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { optimizationStepDao.markRunCanceled(any(), any()) }
        coVerify(exactly = 0) { optimizationStepDao.markRunning(steps[1].id, any(), any()) }
        coVerify(exactly = 0) {
            shellDataSource.executeCommandDetailed(match {
                it is ShellCommandSpec.PackageCompile && it.packageName == secondPackage
            })
        }
    }

    @Test
    fun `given optimization is cancelled during compile when command returns then final state remains canceled`() = runTest {
        val packageName = "com.example.cancel"
        val runId = 800L
        val step = optimizationStep(id = 51L, runId = runId, stepIndex = 0, packageName = packageName)
        val command = ShellCommandSpec.PackageCompile(
            packageName = packageName,
            mode = "speed-profile",
            force = true
        )

        coEvery { packageQuery.queryInstalledPackages() } returns listOf(packageName)
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coJustRun { optimizationStepDao.insertAll(any()) }
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(step)
        coJustRun { optimizationStepDao.markRunning(step.id, "verify", any()) }
        coJustRun { optimizationStepDao.markSucceeded(any(), any(), any(), any(), any(), any()) }
        coJustRun { optimizationStepDao.markRunCanceled(any(), any()) }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(packageName, "speed-profile")
        } returnsMany listOf(
            compilationInfo(packageName, compilerFilter = "verify"),
            compilationInfo(packageName, compilerFilter = "speed-profile", needsOptimization = false)
        )
        coEvery { shellDataSource.executeCommandDetailed(command) } coAnswers {
            repository.cancelOptimization()
            Result.success(ShellCommandResult(exitCode = 0, stdout = "Success", stderr = ""))
        }
        stubPackageDump(packageName, "speed-profile")

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.SPEED_PROFILE,
            forceOptimize = true
        )

        assertTrue(result is Resource.Success)
        assertFalse(repository.optimizationProgress.value.isRunning)
        assertEquals("", repository.optimizationProgress.value.currentAppPackage)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Canceled)
        coVerify(exactly = 1) { optimizationStepDao.markRunCanceled(any(), any()) }
    }

    @Test
    fun `given analysis is cancelled during scan when loop checks cancellation then scan does not finalize as successful`() = runTest {
        val firstPackage = "com.example.first"
        val secondPackage = "com.example.second"

        coEvery { packageQuery.queryInstalledPackages() } returns listOf(firstPackage, secondPackage)
        coEvery {
            compilationResolver.queryPackageCompilationInfo(firstPackage, "speed-profile")
        } answers {
            runBlocking { repository.cancelAnalysis() }
            compilationInfo(firstPackage, compilerFilter = "verify")
        }

        val result = repository.analyzeOptimizationStatus(AppOptimizationType.SPEED_PROFILE)

        assertTrue(result is Resource.Error)
        assertFalse(repository.optimizationAnalysis.value.isScanning)
        assertEquals("", repository.optimizationAnalysis.value.currentPackage)
        assertFalse(repository.optimizationAnalysis.value.hasScanned)
        coVerify(exactly = 0) {
            compilationResolver.queryPackageCompilationInfo(secondPackage, "speed-profile")
        }
    }

    @Test
    fun `given worker cancellation interrupts compile command when stop requested then result is canceled not failed`() = runTest {
        val packageName = "com.example.interrupted"
        val step = optimizationStep(id = 61L, runId = 900L, stepIndex = 0, packageName = packageName)
        val command = ShellCommandSpec.PackageCompile(
            packageName = packageName,
            mode = "speed-profile",
            force = true
        )

        coEvery { packageQuery.queryInstalledPackages() } returns listOf(packageName)
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coJustRun { optimizationStepDao.insertAll(any()) }
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(step)
        coJustRun { optimizationStepDao.markRunning(step.id, "verify", any()) }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(packageName, "speed-profile")
        } returns compilationInfo(packageName, compilerFilter = "verify")
        coEvery { shellDataSource.executeCommandDetailed(command) } coAnswers {
            // Stop flow: repository-side cancel lands first, then WorkManager
            // cancellation aborts the in-flight shell command.
            repository.cancelOptimization()
            throw CancellationException("Worker cancelled")
        }

        var cancellationPropagated = false
        try {
            repository.executeOptimizationCommand(
                mode = AppOptimizationType.SPEED_PROFILE,
                forceOptimize = true
            )
        } catch (_: CancellationException) {
            cancellationPropagated = true
        }

        assertTrue(cancellationPropagated)
        assertFalse(repository.optimizationProgress.value.isRunning)
        assertEquals("", repository.optimizationProgress.value.currentAppPackage)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Canceled)
        assertEquals(0, repository.optimizationProgress.value.failedOrRefusedCount)
    }

    @Test
    fun `given cancelled command surfaces as result failure then package is not counted as failed and run is canceled`() = runTest {
        val packageName = "com.example.wrappedcancel"
        val step = optimizationStep(id = 62L, runId = 901L, stepIndex = 0, packageName = packageName)
        val command = ShellCommandSpec.PackageCompile(
            packageName = packageName,
            mode = "speed-profile",
            force = true
        )

        coEvery { packageQuery.queryInstalledPackages() } returns listOf(packageName)
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coJustRun { optimizationStepDao.insertAll(any()) }
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(step)
        coJustRun { optimizationStepDao.markRunning(step.id, "verify", any()) }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(packageName, "speed-profile")
        } returns compilationInfo(packageName, compilerFilter = "verify")
        // The shell layer wraps execution in runCatching, so worker
        // cancellation can arrive as Result.failure(CancellationException).
        coEvery { shellDataSource.executeCommandDetailed(command) } returns
            Result.failure(CancellationException("Worker cancelled"))

        var cancellationPropagated = false
        try {
            repository.executeOptimizationCommand(
                mode = AppOptimizationType.SPEED_PROFILE,
                forceOptimize = true
            )
        } catch (_: CancellationException) {
            cancellationPropagated = true
        }

        assertTrue(cancellationPropagated)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Canceled)
        assertEquals(0, repository.optimizationProgress.value.failedOrRefusedCount)
        coVerify(exactly = 0) {
            optimizationStepDao.markFailed(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `Android stopping the worker mid-compile pauses the run for resume instead of canceling`() = runTest {
        stubWorkerStopDuringCompile("com.example.androidstop")

        val run = launch {
            repository.executeOptimizationCommand(
                mode = AppOptimizationType.SPEED_PROFILE,
                forceOptimize = true
            )
        }
        run.join()

        assertTrue(run.isCancelled)
        val progress = repository.optimizationProgress.value
        assertTrue(progress.result is OptimizationResult.Paused)
        val reason = (progress.result as OptimizationResult.Paused).reason
        assertEquals(
            "Android stopped the background run. " +
                "Open OptiDroid and press Start with the same mode to resume.",
            reason
        )
        assertFalse(progress.isRunning)
        assertEquals(0, progress.failedOrRefusedCount)
        coVerify(exactly = 0) { optimizationStepDao.markRunCanceled(any(), any()) }
        coVerify(exactly = 0) { optimizationStepDao.markFailed(any(), any(), any(), any(), any()) }
        coVerify(exactly = 1) {
            telemetryRepository.finishRun(any(), OptimizationRunStatus.PAUSED, reason, any(), any())
        }
        coVerify(exactly = 0) {
            telemetryRepository.finishRun(any(), OptimizationRunStatus.CANCELED, any(), any(), any())
        }
    }

    @Test
    fun `Android stop reason from the worker is added to the paused run`() = runTest {
        stubWorkerStopDuringCompile("com.example.androidstopreason")
        launch {
            repository.executeOptimizationCommand(
                mode = AppOptimizationType.SPEED_PROFILE,
                forceOptimize = true
            )
        }.join()

        val result = repository.recordAndroidStop(
            "Android's 6-hour daily limit for background data work was reached"
        )

        assertTrue(result is Resource.Success)
        val progress = repository.optimizationProgress.value
        assertTrue(progress.result is OptimizationResult.Paused)
        val reason = (progress.result as OptimizationResult.Paused).reason
        assertEquals(
            "Android stopped the background run " +
                "(Android's 6-hour daily limit for background data work was reached). " +
                "Open OptiDroid and press Start with the same mode to resume.",
            reason
        )
        coVerify(exactly = 1) {
            telemetryRepository.finishRun(any(), OptimizationRunStatus.PAUSED, reason, any(), any())
        }
    }

    @Test
    fun `Android stop reason is ignored when no run was paused by Android`() = runTest {
        val result = repository.recordAndroidStop("Android's background work quota was used up")

        assertTrue(result is Resource.Success)
        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.None)
        coVerify(exactly = 0) { telemetryRepository.finishRun(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `user Stop before the worker is canceled still cancels instead of pausing`() = runTest {
        stubWorkerStopDuringCompile("com.example.userstop", userStopFirst = true)

        launch {
            repository.executeOptimizationCommand(
                mode = AppOptimizationType.SPEED_PROFILE,
                forceOptimize = true
            )
        }.join()

        assertTrue(repository.optimizationProgress.value.result is OptimizationResult.Canceled)
        coVerify(exactly = 0) {
            telemetryRepository.finishRun(any(), OptimizationRunStatus.PAUSED, any(), any(), any())
        }
    }

    @Test
    fun `resuming a run left RUNNING reports Android's memory limiter as the interruption`() = runTest {
        repository = createRepository(
            processExitHistory = object : ProcessExitHistory {
                override fun latestExit() = ProcessExitRecord(
                    timestampMs = 2_000L,
                    // Android 17.0/17.1 report memory-limiter kills as REASON_OTHER.
                    reason = 13,
                    description = "MemoryLimiter:AnonSwap"
                )
            }
        )
        useKnownResumeRuntime()
        val runId = 95L
        stubSinglePendingResume(runId, runTelemetry(runId, startedAtMs = 1_000L))

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.SPEED_PROFILE,
            forceOptimize = true
        )

        assertTrue(result is Resource.Success)
        val interruption = repository.logEntries.value
            .single { it.message == "Previous attempt interrupted" }
        assertEquals(
            "Android ended OptiDroid because of Android's per-app memory limit (MemoryLimiter:AnonSwap).",
            interruption.detail
        )
    }

    @Test
    fun `resuming a paused run does not report an interruption`() = runTest {
        useKnownResumeRuntime()
        val runId = 96L
        stubSinglePendingResume(
            runId,
            runTelemetry(runId, startedAtMs = 1_000L).copy(status = OptimizationRunStatus.PAUSED)
        )

        val result = repository.executeOptimizationCommand(
            mode = AppOptimizationType.SPEED_PROFILE,
            forceOptimize = true
        )

        assertTrue(result is Resource.Success)
        assertTrue(repository.logEntries.value.none { it.message == "Previous attempt interrupted" })
    }

    @Test
    fun `given worker cancellation interrupts scan then analysis stops without a failure log`() = runTest {
        val firstPackage = "com.example.first"

        coEvery { packageQuery.queryInstalledPackages() } returns listOf(firstPackage)
        coEvery {
            compilationResolver.queryPackageCompilationInfo(firstPackage, "speed-profile")
        } answers {
            throw CancellationException("Worker cancelled")
        }

        val result = repository.analyzeOptimizationStatus(AppOptimizationType.SPEED_PROFILE)

        assertTrue(result is Resource.Error)
        assertFalse(repository.optimizationAnalysis.value.isScanning)
        assertEquals("", repository.optimizationAnalysis.value.currentPackage)
        assertFalse(repository.optimizationAnalysis.value.hasScanned)
        // A user-visible ERROR entry would misreport the cancellation as a failure.
        assertFalse(repository.logEntries.value.any { it.type == LogEntryType.ERROR })
    }

    /**
     * Stubs a one-package batch whose compile command is interrupted by WorkManager
     * stopping the worker, which cancels the coroutine running the batch.
     */
    private fun stubWorkerStopDuringCompile(packageName: String, userStopFirst: Boolean = false) {
        val step = optimizationStep(id = 71L, runId = 910L, stepIndex = 0, packageName = packageName)
        val command = ShellCommandSpec.PackageCompile(
            packageName = packageName,
            mode = "speed-profile",
            force = true
        )
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(packageName)
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coJustRun { optimizationStepDao.insertAll(any()) }
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns listOf(step)
        coJustRun { optimizationStepDao.markRunning(step.id, "verify", any()) }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(packageName, "speed-profile")
        } returns compilationInfo(packageName, compilerFilter = "verify")
        coEvery { telemetryRepository.getRun(any()) } answers { runTelemetry(firstArg()) }
        coEvery { shellDataSource.executeCommandDetailed(command) } coAnswers {
            if (userStopFirst) repository.cancelOptimization()
            currentCoroutineContext().cancel()
            throw CancellationException("Work stopped")
        }
    }

    /** Stubs a resumable run with one pending package that then compiles successfully. */
    private fun stubSinglePendingResume(runId: Long, telemetry: OptimizationRunTelemetry?) {
        val pendingPackage = "com.example.resumed"
        val pendingStep = optimizationStep(
            id = 31L,
            runId = runId,
            stepIndex = 0,
            packageName = pendingPackage
        ).withResumeIdentity()
        val pendingCommand = ShellCommandSpec.PackageCompile(
            packageName = pendingPackage,
            mode = "speed-profile",
            force = true
        )
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns runId
        coEvery { optimizationStepDao.getStepsForRun(runId) } returns listOf(pendingStep)
        coEvery { optimizationStepDao.prepareResumedRun(runId, any()) } returns listOf(pendingStep)
        coEvery { telemetryRepository.getRun(runId) } returns telemetry
        coJustRun { optimizationStepDao.markRunning(pendingStep.id, "verify", any()) }
        coEvery {
            compilationResolver.queryPackageCompilationInfo(pendingPackage, "speed-profile")
        } returnsMany listOf(
            compilationInfo(pendingPackage, compilerFilter = "verify"),
            compilationInfo(pendingPackage, compilerFilter = "speed-profile", needsOptimization = false)
        )
        coEvery { shellDataSource.executeCommandDetailed(pendingCommand) } returns
            Result.success(ShellCommandResult(exitCode = 0, stdout = "Success", stderr = ""))
        stubPackageDump(pendingPackage, "speed-profile")
    }

    private fun runTelemetry(runId: Long, startedAtMs: Long = 1L) = OptimizationRunTelemetry(
        runId = runId,
        modeKey = "SPEED_PROFILE",
        requestedCompilerFilter = "speed-profile",
        fullDexoptScope = false,
        forceOptimize = true,
        status = OptimizationRunStatus.RUNNING,
        startedAtMs = startedAtMs,
        storageBefore = allowedStorageSnapshot(),
        appVersionName = "test",
        appVersionCode = 1L,
        deviceManufacturer = "samsung",
        deviceModel = "SM-S948U",
        sdkInt = 37,
        buildFingerprint = "resume-build",
        artModuleVersion = "resume-art"
    )

    private fun useKnownResumeRuntime() {
        val field = AdbRepositoryImpl::class.java.getDeclaredField("runtimeIdentity")
            .apply { isAccessible = true }
        val identity = field.get(repository)
        identity.javaClass.getDeclaredField("androidBuild").apply { isAccessible = true }
            .set(identity, "resume-build")
        identity.javaClass.getDeclaredField("artModuleVersion").apply { isAccessible = true }
            .set(identity, "resume-art")
    }

    private fun OptimizationStepEntity.withResumeIdentity(updateTimeMs: Long? = null) = copy(
        androidBuild = "resume-build",
        artModuleVersion = "resume-art",
        packageLastUpdateTimeMs = updateTimeMs
    )

    private fun optimizationStep(
        id: Long,
        runId: Long,
        stepIndex: Int,
        packageName: String,
        status: String = OptimizationStepStatus.PENDING,
        skippedCount: Int = 0
    ): OptimizationStepEntity = OptimizationStepEntity(
        id = id,
        runId = runId,
        stepIndex = stepIndex,
        totalSteps = 2,
        skippedCount = skippedCount,
        packageName = packageName,
        mode = "speed-profile",
        forceOptimize = true,
        status = status,
        createdAtMs = 1_000L + stepIndex,
        updatedAtMs = 1_000L + stepIndex
    )

    private fun compilationInfo(
        packageName: String,
        compilerFilter: String,
        needsOptimization: Boolean = true
    ): AppCompilationInfo = AppCompilationInfo(
        packageName = packageName,
        compilerFilter = compilerFilter,
        lastCompilationTimeMs = null,
        lastUpdateTimeMs = null,
        oatFileExists = compilerFilter != "verify",
        needsOptimization = needsOptimization
    )

    private fun stubPackageDump(packageName: String, compilerFilter: String) {
        coEvery {
            shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageDump(packageName))
        } returns Result.success(
            ShellCommandResult(
                exitCode = 0,
                stdout = """
                    Dexopt state:
                      [$packageName]
                        arm64: [status=$compilerFilter] [reason=cmdline]
                """.trimIndent(),
                stderr = ""
            )
        )
    }

    private suspend fun assertGuardPausesAfterFirstCompile(blockedSnapshot: DeviceGuardSnapshot) {
        val firstPackage = "com.example.completed"
        val pendingPackage = "com.example.pending"
        val steps = listOf(
            optimizationStep(id = 101L, runId = 1_001L, stepIndex = 0, packageName = firstPackage),
            optimizationStep(id = 102L, runId = 1_001L, stepIndex = 1, packageName = pendingPackage)
        )
        var deviceSnapshot = allowedDeviceGuardSnapshot()
        coEvery { deviceGuardRepository.getDeviceGuardSnapshot() } answers {
            Resource.Success(deviceSnapshot)
        }
        coEvery { packageQuery.queryInstalledPackages() } returns listOf(firstPackage, pendingPackage)
        coEvery { optimizationStepDao.findLatestResumableRunId("SPEED_PROFILE", true) } returns null
        coEvery { optimizationStepDao.findStableAdjustedOutcome(any(), any(), any(), any(), any(), any()) } returns null
        coEvery { optimizationStepDao.getStepsForRun(any()) } returns steps
        coEvery { compilationResolver.queryPackageCompilationInfo(any(), "speed-profile") } answers {
            compilationInfo(firstArg(), compilerFilter = "verify")
        }
        stubPackageDump(firstPackage, "speed-profile")
        stubPackageDump(pendingPackage, "speed-profile")
        coEvery {
            shellDataSource.executeCommandDetailed(match { it is ShellCommandSpec.PackageCompile })
        } answers {
            deviceSnapshot = blockedSnapshot
            Result.success(ShellCommandResult(0, """
                DexContainerFileDexoptResult{actualCompilerFilter=speed-profile, status=PERFORMED, sizeBytes=100, sizeBeforeBytes=50}
                Final Status: PERFORMED
            """.trimIndent(), ""))
        }

        val result = repository.executeOptimizationCommand(AppOptimizationType.SPEED_PROFILE, true)

        assertTrue(result is Resource.Error)
        val progress = repository.optimizationProgress.value
        assertTrue(progress.result is OptimizationResult.Paused)
        assertFalse(progress.isRunning)
        assertEquals(1, progress.processedCount)
        assertEquals(1, progress.optimizedSucceededCount)
        assertEquals(0, progress.failedOrRefusedCount)
        assertEquals("", progress.currentAppPackage)
        coVerify(exactly = 1) {
            shellDataSource.executeCommandDetailed(ShellCommandSpec.PackageCompile(firstPackage, "speed-profile"))
        }
        coVerify(exactly = 0) {
            shellDataSource.executeCommandDetailed(match {
                it is ShellCommandSpec.PackageCompile && it.packageName == pendingPackage
            })
        }
        coVerify(exactly = 0) { optimizationStepDao.markRunning(steps[1].id, any(), any()) }
        coVerify(exactly = 0) { optimizationStepDao.markRunCanceled(any(), any()) }
    }

    private fun allowedDeviceGuardSnapshot(
        batteryPercent: Int = 80,
        thermalStatus: Int = 0,
        standbyBucket: StandbyBucket = StandbyBucket.Active
    ): DeviceGuardSnapshot = DeviceGuardSnapshot(
        batteryPercent = batteryPercent,
        thermalStatus = ThermalStatusSnapshot(
            statusCode = thermalStatus,
            label = "none",
            rawOutput = "mStatus=$thermalStatus"
        ),
        standbyBucket = StandbyBucketSnapshot(
            bucket = standbyBucket,
            rawValue = standbyBucket.name.lowercase()
        )
    )

    private fun allowedStorageSnapshot() = StorageSnapshot(
        totalBytes = 256L * 1024L * 1024L * 1024L,
        availableBytes = 64L * 1024L * 1024L * 1024L,
        capturedAtMs = 1L
    )

    private companion object {
        /** `cmd package help` excerpt as printed by One UI 8.5 / Android 16 on the S23 Ultra. */
        private val ONE_UI_85_PACKAGE_HELP = """
            Package manager (package) commands:
              help
              compile [-r COMPILATION_REASON] [-m COMPILER_FILTER] [-p PRIORITY] [-f] [--primary-dex] [--secondary-dex] [--include-dependencies] [--full] [--split SPLIT_NAME] [--reset] [--force-merge-profile] [-v[:LOG_TAGS]] [-a | PACKAGE_NAME]
                -m: select compilation mode
                Available options for the compiler filter:
                  speed
                  speed-profile
                  verify
                --full Dexopt all above. (Recommended)
                -v[:LOG_TAGS] Enable verbose logging
              reconcile-secondary-dex-files
        """.trimIndent()
    }
}
