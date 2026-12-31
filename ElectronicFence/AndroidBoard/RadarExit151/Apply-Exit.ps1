[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project)
$ErrorActionPreference='Stop'
$utf8=[Text.UTF8Encoding]::new($false)
$Project=(Resolve-Path -LiteralPath $Project).Path
$src=Join-Path $Project 'app\src\main\java\com\sr71\radar'
$main=Join-Path $src 'MainActivity.kt'
$manifest=Join-Path $Project 'app\src\main\AndroidManifest.xml'
function Read-ExitText([string]$file){[IO.File]::ReadAllText($file).Replace([string][char]13,'')}
function Replace-ExitOnce([string]$body,[string]$old,[string]$new){
    if(!$body.Contains($old) -or $body.IndexOf($old) -ne $body.LastIndexOf($old)){throw "Source mismatch near $old"}
    $body.Replace($old,$new)
}
$text=Read-ExitText $main
$start=$text.IndexOf('    // 退出密码框')
$finish=$text.IndexOf('    // ---------- U 盘导出提示卡')
if($start -lt 0 -or $finish -le $start -or !$text.Substring($start,$finish-$start).Contains('private fun authorizedExit()')){throw 'Unexpected exit flow'}
$exit=@'
    private var exitDialog: android.app.Dialog? = null
    @Volatile private var exitRequested = false

    private fun showExitDialog() {
        if (isFinishing || isDestroyed || exitRequested || exitDialog?.isShowing == true) return
        exitDialog = ExitControls.ask(this, AppConfig.adminPw, ::authorizedExit)
    }

    private fun authorizedExit(): Boolean {
        val desktop = try { ExitControls.desktop(this) } catch (_: RuntimeException) { null }
            ?: return false
        return ExitPolicy.leave(
            mark = {
                WatchdogService.authorizeManualExit(this)
                WatchdogService.isManualExit(this)
            },
            openDesktop = {
                try { startActivity(desktop); true } catch (_: RuntimeException) { false }
            },
            undoMark = {
                WatchdogService.clearManualExit(this)
                WatchdogService.ensureRunning(this)
            },
            close = {
                exitRequested = true
                running.set(false)
                aiRunning.set(false)
                handler.removeCallbacks(tickRunnable)
                stopService(Intent(this, WatchdogService::class.java))
                finishAndRemoveTask()
            }
        )
    }

'@
$text=$text.Substring(0,$start)+$exit.Replace([string][char]13,'')+[char]10+$text.Substring($finish)
$text=$text.Replace('import android.content.pm.PackageManager'+[char]10,'').Replace('import android.provider.Settings'+[char]10,'')
$text=Replace-ExitOnce $text '        railBtns = railList' @'
        railBtns = railList
        ExitControls.addTo(functionRow) { showExitDialog() }
'@
$text=Replace-ExitOnce $text ("        functionRow.addView(tvRangeInfo)"+[char]10+"        functionRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))") @'
        tvRangeInfo.setSingleLine()
        tvRangeInfo.ellipsize = android.text.TextUtils.TruncateAt.END
        functionRow.addView(tvRangeInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
'@
$text=Replace-ExitOnce $text '    override fun onDestroy() {' @'
    override fun onDestroy() {
        exitDialog?.dismiss()
        exitDialog = null
'@
$text=Replace-ExitOnce $text '    private fun openCan() {' @'
    @Synchronized
    private fun openCan() {
        if (exitRequested) return
'@
$text=Replace-ExitOnce $text '        if (canFd >= 0) socketCan.socketcanClose(canFd)' @'
        synchronized(this) {
            if (canFd >= 0) socketCan.socketcanClose(canFd)
            canFd = -1
        }
'@
$text=Replace-ExitOnce $text '        connected = true' @'
        if (exitRequested) {
            socketCan.socketcanClose(canFd)
            canFd = -1
            return
        }
        connected = true
'@
$text=Replace-ExitOnce $text '        running.set(true)' @'
        running.set(true)
        if (exitRequested) { running.set(false); return }
'@
$text=Replace-ExitOnce $text '                    Thread.sleep(2000)' @'
                    Thread.sleep(2000)
                    if (exitRequested) break
'@
$m=Replace-ExitOnce (Read-ExitText $manifest) '    <application' @'
    <queries>
        <intent>
            <action android:name="android.intent.action.MAIN" />
            <category android:name="android.intent.category.HOME" />
        </intent>
    </queries>

    <application
'@
$testDir=Join-Path $Project 'app\src\test\java\com\sr71\radar'
New-Item -ItemType Directory -Path $testDir -Force |Out-Null
foreach($f in @('ExitPolicy.kt','ExitControls.kt')){
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot $f) -Destination $src -Force
}
Copy-Item -LiteralPath "$PSScriptRoot\ExitPolicyTest.kt" -Destination $testDir -Force
[IO.File]::WriteAllText($main,$text.Replace([string][char]13,''),$utf8)
[IO.File]::WriteAllText($manifest,$m.Replace([string][char]13,''),$utf8)
