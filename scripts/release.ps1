# 本地一键发版：改版本号 → 提交 → 打 tag → 推送，GitHub Actions 自动编译并生成 Release
#
# 用法（在工程根目录）：
#   .\scripts\release.ps1                 # 用当前 build.gradle.kts 里的版本号直接发版
#   .\scripts\release.ps1 -Bump patch     # 补丁位 +1 后发版（1.4.0 → 1.4.1）
#   .\scripts\release.ps1 -Bump minor     # 次版本 +1（1.4.0 → 1.5.0）
#   .\scripts\release.ps1 -Bump major     # 主版本 +1（1.4.0 → 2.0.0）
#   .\scripts\release.ps1 -Bump patch -NoPush   # 只改版本、提交、打 tag，不推送

param(
    [ValidateSet('none', 'patch', 'minor', 'major')]
    [string]$Bump = 'none',
    [switch]$NoPush
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $root

$gradleFile = Join-Path $root 'app\build.gradle.kts'
$text = [IO.File]::ReadAllText($gradleFile, [Text.Encoding]::UTF8)

$code = [int]([regex]::Match($text, 'versionCode\s*=\s*(\d+)').Groups[1].Value)
$name = [regex]::Match($text, 'versionName\s*=\s*"([^"]+)"').Groups[1].Value
if (-not $name) { throw "读不到 versionName，检查 app/build.gradle.kts" }

Write-Output "当前版本：$name ($code)"

if ($Bump -ne 'none') {
    $parts = $name.Split('.')
    $major = [int]$parts[0]; $minor = [int]$parts[1]; $patch = [int]$parts[2]
    switch ($Bump) {
        'major' { $major++; $minor = 0; $patch = 0 }
        'minor' { $minor++; $patch = 0 }
        'patch' { $patch++ }
    }
    $newName = "$major.$minor.$patch"
    $newCode = $code + 1
    $text = $text -replace 'versionCode\s*=\s*\d+', "versionCode = $newCode"
    $text = $text -replace 'versionName\s*=\s*"[^"]+"', "versionName = `"$newName`""
    [IO.File]::WriteAllText($gradleFile, $text, (New-Object Text.UTF8Encoding($false)))
    Write-Output "版本已更新：$name -> $newName ($newCode)"
    $name = $newName
}

$tag = "v$name"

$status = git status --porcelain
if ($status) {
    git add -A
    git commit -q -m "release: $tag"
    Write-Output "已提交：release: $tag"
} else {
    Write-Output "工作区没有改动，跳过提交"
}

$exists = git tag --list $tag
if ($exists) {
    Write-Output "tag $tag 已存在，跳过创建（要重发就删掉重打：git tag -d $tag）"
} else {
    git tag -a $tag -m "隔空手势 $tag"
    Write-Output "已创建 tag：$tag"
}

if ($NoPush) {
    Write-Output "已按 -NoPush 跳过推送。手动推送：git push origin main; git push origin $tag"
    return
}

git push origin main
git push origin $tag
Write-Output "已推送。GitHub Actions 会自动编译并生成 Release："
Write-Output "  https://github.com/Y-NanLi/AirGesture/releases/tag/$tag"
