$ErrorActionPreference = 'Stop'

$projectDir = $PSScriptRoot
$jarPath = Join-Path $projectDir 'target/umm-oa-back-0.1.0-SNAPSHOT.jar'
$wrapper = Join-Path $projectDir 'mvnw.cmd'
$port = 8080
$startupMutex = $null
$startupMutexHeld = $false

function Release-StartupLock {
    if ($script:startupMutexHeld) {
        $script:startupMutex.ReleaseMutex()
        $script:startupMutexHeld = $false
    }
}

try {
    # Keep stop/build/start atomic across desktop shortcuts and background launchers.
    $mutexName = 'Local\UMMOA.Backend.Start.' + ($projectDir.ToLowerInvariant() -replace '[^a-z0-9]', '_')
    $startupMutex = New-Object System.Threading.Mutex($false, $mutexName)
    try {
        $startupMutexHeld = $startupMutex.WaitOne(0)
    } catch [System.Threading.AbandonedMutexException] {
        $startupMutexHeld = $true
    }
    if (-not $startupMutexHeld) {
        Write-Host '[INFO] This backend is already building or starting in another launcher. No duplicate build was started.' -ForegroundColor Yellow
        exit 0
    }
    $databaseConfigPath = Join-Path $projectDir '.env.database'
    if (Test-Path -LiteralPath $databaseConfigPath) {
        $databaseSettings = @{}
        foreach ($line in Get-Content -LiteralPath $databaseConfigPath) {
            $trimmed = $line.Trim()
            if (-not $trimmed -or $trimmed.StartsWith('#')) { continue }
            if ($trimmed -notmatch '^([A-Za-z_][A-Za-z0-9_]*)=(.*)$') {
                throw "Invalid database config line in $databaseConfigPath. Use KEY=VALUE format."
            }
            $databaseSettings[$Matches[1]] = $Matches[2].Trim()
        }

        $databaseTarget = [string]$databaseSettings['DB_TARGET']
        if ($databaseTarget -notin @('dev', 'prod')) {
            throw "DB_TARGET in $databaseConfigPath must be 'dev' or 'prod'."
        }
        foreach ($requiredSetting in @('DB_HOST', 'DB_PORT', 'DB_USERNAME', 'DB_PASSWORD')) {
            if (-not $databaseSettings.ContainsKey($requiredSetting)) {
                throw "Missing $requiredSetting in $databaseConfigPath."
            }
        }
        $databasePort = 0
        if (-not [int]::TryParse([string]$databaseSettings['DB_PORT'], [ref]$databasePort) -or $databasePort -lt 1 -or $databasePort -gt 65535) {
            throw "DB_PORT in $databaseConfigPath must be between 1 and 65535."
        }

        $databaseName = if ($databaseTarget -eq 'prod') { 'umm_oa_prod' } else { 'umm_oa_dev' }
        $databaseHost = [string]$databaseSettings['DB_HOST']
        $env:SPRING_PROFILES_ACTIVE = 'mysql'
        $env:DB_URL = "jdbc:mysql://${databaseHost}:${databasePort}/${databaseName}?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"
        $env:DB_USERNAME = [string]$databaseSettings['DB_USERNAME']
        $env:DB_PASSWORD = [string]$databaseSettings['DB_PASSWORD']
        $env:DB_BOOTSTRAP_ENABLED = 'false'
        $env:APP_DATABASE_MIGRATIONS_ENABLED = if ($databaseTarget -eq 'dev') { 'true' } else { 'false' }
        Write-Host "[INFO] Database target: $databaseTarget ($databaseName on ${databaseHost}:$databasePort)"
    } else {
        Write-Host '[WARN] back/.env.database was not found; using inherited environment or the default local H2 database.' -ForegroundColor Yellow
    }

    if ($env:SERVER_PORT) {
        if (-not [int]::TryParse($env:SERVER_PORT, [ref]$port) -or $port -lt 1 -or $port -gt 65535) {
            throw 'SERVER_PORT must be a number between 1 and 65535.'
        }
    }
    if (-not (Test-Path -LiteralPath $wrapper)) {
        throw "Maven Wrapper was not found: $wrapper"
    }
    $externalToolchain = if ($env:UMM_OA_TOOLCHAIN) { $env:UMM_OA_TOOLCHAIN } elseif (Test-Path -LiteralPath 'E:\tool') { 'E:\tool' } else { $null }
    $jdkCandidates = @(
        $env:JAVA_HOME
        $(if ($externalToolchain) { Get-ChildItem -Path $externalToolchain -Filter java.exe -Recurse -File -ErrorAction SilentlyContinue | ForEach-Object { Split-Path (Split-Path $_.FullName -Parent) -Parent } })
        (Get-ChildItem -Path "$env:LOCALAPPDATA/umm-oa/toolchain" -Filter java.exe -Recurse -File -ErrorAction SilentlyContinue | ForEach-Object { Split-Path (Split-Path $_.FullName -Parent) -Parent })
        (Join-Path $env:USERPROFILE '.jdks/jdk-17.0.21')
        (Get-ChildItem -Path "$env:LOCALAPPDATA/Programs/Microsoft/jdk-17*", "$env:ProgramFiles/Eclipse Adoptium/jdk-17*", "$env:ProgramFiles/Java/jdk-17*" -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | ForEach-Object { $_.FullName })
    )
    $javaOnPath = Get-Command java.exe -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($javaOnPath) {
        $jdkCandidates += Split-Path (Split-Path $javaOnPath.Source -Parent) -Parent
    }
    $jdk = $null
    foreach ($candidate in ($jdkCandidates | Where-Object { $_ } | Select-Object -Unique)) {
        $java = Join-Path $candidate 'bin/java.exe'
        $javac = Join-Path $candidate 'bin/javac.exe'
        if (-not (Test-Path -LiteralPath $java) -or -not (Test-Path -LiteralPath $javac)) { continue }
        $previousErrorActionPreference = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        $null = & $java -version 2>&1
        $javaExitCode = $LASTEXITCODE
        $compilerVersion = (& $javac -version 2>&1 | Out-String)
        $compilerExitCode = $LASTEXITCODE
        $ErrorActionPreference = $previousErrorActionPreference
        if ($javaExitCode -ne 0 -or $compilerExitCode -ne 0 -or $compilerVersion -notmatch '(?:javac|version)\s+(?:17|1[8-9]|[2-9][0-9])(?:\.|$)') { continue }
        $jdk = $candidate
        break
    }
    if (-not $jdk) {
        throw 'JDK 17 or newer was not found. Set JAVA_HOME to your JDK installation.'
    }
    $env:JAVA_HOME = $jdk
    $env:PATH = (Join-Path $jdk 'bin') + ';' + $env:PATH

    # Recognize this project's exact JAR, and the previous desktop spring-boot:run launcher.
    # Never stop another application merely because it owns the configured port.
    $javaProcesses = @(Get-CimInstance Win32_Process -Filter "Name = 'java.exe' OR Name = 'javaw.exe'")
    $projectPattern = [regex]::Escape($projectDir.TrimEnd('\').Replace('/', '\'))
    $mavenParents = @($javaProcesses | Where-Object {
        $_.CommandLine -match ('(?i)(?:^|\s)"?-Dmaven\.multiModuleProjectDirectory="?' + $projectPattern + '[\\/]?"?(?:\s|$)') -and
        $_.CommandLine -match '(?:^|\s)spring-boot:run(?:\s|$)'
    })
    $mavenIds = @($mavenParents | ForEach-Object { $_.ProcessId })
    $backends = @($javaProcesses | Where-Object {
        $match = [regex]::Match([string]$_.CommandLine, '(?i)(?:^|\s)-jar\s+(?:"([^"]+)"|(\S+))')
        $isProjectJar = $false
        if ($match.Success) {
            $argument = if ($match.Groups[1].Success) { $match.Groups[1].Value } else { $match.Groups[2].Value }
            $isProjectJar = $argument.Replace('/', '\') -ieq $jarPath.Replace('/', '\')
        }
        $isProjectJar -or ($_.ParentProcessId -in $mavenIds -and $_.CommandLine -match '(?:^|\s)com\.seal\.oa\.UmmOaApplication(?:\s|$)')
    })
    $backendIds = @($backends | ForEach-Object { $_.ProcessId })
    $listeners = @(Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue)
    foreach ($listener in $listeners) {
        if ($listener.OwningProcess -notin $backendIds) {
            throw "Port $port is used by another application (PID $($listener.OwningProcess)). Close that application before starting this backend."
        }
    }

    Write-Host "[INFO] Project: $projectDir"
    Write-Host "[INFO] JDK: $jdk"
    Write-Host "[INFO] URL: http://127.0.0.1:$port"
    # Release the existing JAR before clean/package, since Windows locks running JAR files.
    foreach ($backend in @($backends) + @($mavenParents)) {
        $runningProcess = Get-Process -Id $backend.ProcessId -ErrorAction SilentlyContinue
        if ($runningProcess) {
            Write-Host "[INFO] Stopping the previous UMM OA backend (PID $($backend.ProcessId))..."
            try {
                Stop-Process -InputObject $runningProcess -ErrorAction Stop
                if (-not $runningProcess.WaitForExit(30000)) {
                    throw "The previous backend did not stop (PID $($backend.ProcessId))."
                }
            } finally {
                $runningProcess.Dispose()
            }
        }
    }
    if (@(Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue).Count -gt 0) {
        throw "Port $port is still in use. The backend was not started."
    }

    # Relative data/uploads paths must always resolve inside back, even from the desktop.
    Push-Location -LiteralPath $projectDir
    try {
        Write-Host '[INFO] Building a fresh backend JAR: clean package (tests skipped)...'
        # Use the wrapper's PowerShell resolver without nesting its batch FOR command.
        $resolverCode = '$ErrorActionPreference = ''Stop''; $ProgressPreference = ''SilentlyContinue''; $scriptDir = ''' + $projectDir.Replace("'", "''") + '''; $script = ''mvnw.cmd''; & ([scriptblock]::Create((Get-Content -LiteralPath (Join-Path $scriptDir $script) -Raw)))'
        $encodedResolver = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($resolverCode))
        $windowsPowerShell = Get-Command powershell.exe -ErrorAction SilentlyContinue | Select-Object -First 1
        if (-not $windowsPowerShell) {
            throw 'Windows PowerShell was not found; it is required to resolve the Maven Wrapper.'
        }
        $resolverOutput = @(& $windowsPowerShell.Source -NoLogo -NoProfile -EncodedCommand $encodedResolver)
        $mavenLine = $resolverOutput | Where-Object { $_ -like 'MVN_CMD=*' } | Select-Object -Last 1
        # The hybrid wrapper uses exit $?; PowerShell converts successful $true to exit code 1.
        # Validate its returned executable here; the actual build exit code is checked below.
        if (-not $mavenLine) {
            throw 'Maven Wrapper did not return a Maven executable.'
        }
        $mavenCommand = $mavenLine.Substring('MVN_CMD='.Length)
        if (-not (Test-Path -LiteralPath $mavenCommand)) {
            throw "Maven executable was not found: $mavenCommand"
        }
        $build = Start-Process -FilePath $env:ComSpec -ArgumentList @(
            '/d', '/e:on', '/s', '/c', ('""' + $mavenCommand + '" -B -DskipTests clean package"')
        ) -WorkingDirectory $projectDir -NoNewWindow -Wait -PassThru
        if ($build.ExitCode -ne 0) {
            throw 'Build failed. No old JAR will be started. Fix the error above and run start-local.bat again.'
        }
        if (-not (Test-Path -LiteralPath $jarPath)) {
            throw "Build completed but the backend JAR was not found: $jarPath"
        }
        $jar = Get-Item -LiteralPath $jarPath
        if ($jar.Length -eq 0) {
            throw "The rebuilt JAR is empty: $jarPath"
        }
        Write-Host "[INFO] JAR: $($jar.FullName)"
        Write-Host "[INFO] Built: $($jar.LastWriteTime.ToString('yyyy-MM-dd HH:mm:ss'))"
        Write-Host "[INFO] Size: $($jar.Length) bytes"
        if (-not $env:DB_URL -and -not $env:SPRING_PROFILES_ACTIVE) {
            Write-Host "[INFO] Local database: $(Join-Path $projectDir 'data/umm_oa.mv.db')"
        }
        Write-Host '[INFO] Starting the freshly rebuilt backend. Wait for the Spring Boot Started message.'
        Write-Host '[INFO] Press Ctrl+C or close this window to stop the backend.'
        $backendProcess = Start-Process -FilePath (Join-Path $jdk 'bin/java.exe') -ArgumentList @(
            '-Dfile.encoding=UTF-8', '-jar', ('"' + $jarPath + '"'), "--server.port=$port"
        ) -WorkingDirectory $projectDir -NoNewWindow -PassThru
        $ready = $false
        $startupDeadline = (Get-Date).AddSeconds(90)
        while ((Get-Date) -lt $startupDeadline) {
            $backendProcess.Refresh()
            if ($backendProcess.HasExited) { break }
            $ownListener = @(Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Where-Object { $_.OwningProcess -eq $backendProcess.Id })
            if ($ownListener.Count -gt 0) {
                try {
                    $health = Invoke-RestMethod -Uri "http://127.0.0.1:$port/captchaImage" -TimeoutSec 3
                    if ($health.code -eq 200) { $ready = $true; break }
                } catch { }
            }
            Start-Sleep -Milliseconds 500
        }
        if (-not $ready) {
            if (-not $backendProcess.HasExited) { Stop-Process -Id $backendProcess.Id -ErrorAction SilentlyContinue }
            throw 'The rebuilt backend did not become ready. See its startup output above.'
        }
        Write-Host "[INFO] Backend is ready: http://127.0.0.1:$port (PID $($backendProcess.Id))."
        # A later intentional launch may now restart this instance; concurrent launches during build/start are blocked.
        Release-StartupLock
        $backendProcess.WaitForExit()
        $backendExit = $backendProcess.ExitCode
        if ($backendExit -ne 0) {
            throw "Backend exited with code $backendExit. See the error above."
        }
    } finally {
        Pop-Location
    }
    exit $backendExit
} catch {
    Write-Host "[ERROR] $($_.Exception.Message)" -ForegroundColor Red
    exit 1
} finally {
    Release-StartupLock
    if ($null -ne $startupMutex) { $startupMutex.Dispose() }
}
