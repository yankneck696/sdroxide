# Makes the key that signs the Android app, and stores it in the repository's GitHub secrets.
# Run it once. Every later version must be signed with this same key, or Android refuses to
# install it over the last one, so keep the backup folder private and safe.
#
#   powershell -ExecutionPolicy Bypass -File make-key.ps1
param(
    [string]$Repo = 'yankneck696/sdroxide',
    [string]$Folder = (Join-Path ([Environment]::GetFolderPath('Desktop')) 'SDRoxide signing key - KEEP PRIVATE'),
    [switch]$KeyOnly
)
$ErrorActionPreference = 'Stop'
$keyFile = Join-Path $Folder 'sdroxide-remote.pfx'
$passwordFile = Join-Path $Folder 'password.txt'

function Stop-Here([string]$Words) {
    Write-Host ''
    Write-Host $Words -ForegroundColor Yellow
    exit 1
}

if (-not $KeyOnly) {
    if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
        Stop-Here 'The GitHub command-line tool (gh) was not found. Open a new Command Prompt and try again.'
    }
    # Asks for something only a signed-in owner may see, before anything is made.
    $null = gh api "repos/$Repo/actions/permissions"
    if ($LASTEXITCODE -ne 0) { Stop-Here "GitHub did not let you in. Run: gh auth login -h github.com -p https -w" }
}

if (Test-Path $keyFile) {
    Write-Host 'Using the key already in the backup folder.'
    $password = (Get-Content -Raw $passwordFile).Trim()
} else {
    $bytes = New-Object byte[] 24
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    $random.GetBytes($bytes)
    $random.Dispose()
    $password = -join ($bytes | ForEach-Object { $_.ToString('x2') })
    $null = New-Item -ItemType Directory -Force -Path $Folder
    $cert = New-SelfSignedCertificate -Type Custom -Subject 'CN=SDRoxide Remote' `
        -CertStoreLocation 'Cert:\CurrentUser\My' -KeyAlgorithm RSA -KeyLength 4096 `
        -HashAlgorithm SHA256 -KeyExportPolicy Exportable -NotAfter (Get-Date).AddYears(40)
    try {
        $secure = ConvertTo-SecureString $password -AsPlainText -Force
        Set-Content -Path $passwordFile -Value $password -Encoding ASCII
        $null = Export-PfxCertificate -Cert $cert -FilePath $keyFile -Password $secure
    } finally {
        Remove-Item -Path "Cert:\CurrentUser\My\$($cert.Thumbprint)" -DeleteKey
    }
    Write-Host 'Key made.'
}
if ($KeyOnly) { exit 0 }

$text = [Convert]::ToBase64String([IO.File]::ReadAllBytes($keyFile))
gh secret set ANDROID_KEYSTORE_B64 -R $Repo --body $text
if ($LASTEXITCODE -ne 0) { Stop-Here 'GitHub did not take the key.' }
gh secret set ANDROID_KEYSTORE_PASSWORD -R $Repo --body $password
if ($LASTEXITCODE -ne 0) { Stop-Here 'GitHub did not take the password.' }
Write-Host 'Key stored on GitHub.'

# Build again, now with the key: that publishes the download page.
$run = gh run list -R $Repo --branch android-app --workflow Android -L 1 --json databaseId --jq '.[0].databaseId'
if ($run) { gh run rerun $run -R $Repo }
if (-not $run -or $LASTEXITCODE -ne 0) {
    Stop-Here 'The key is stored, but the build did not start by itself.'
}
Write-Host ''
Write-Host 'Done. The download page will be ready in about 10 minutes.' -ForegroundColor Green
Write-Host "Backup of the key: $Folder"
Write-Host 'Copy that folder somewhere safe, and never share it.'
