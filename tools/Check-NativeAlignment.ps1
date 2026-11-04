param([Parameter(Mandatory=$true)][string]$Apk)
$ErrorActionPreference='Stop'
$archive=[IO.Compression.ZipFile]::OpenRead([IO.Path]::GetFullPath($Apk))
try {
    $results=foreach ($entry in $archive.Entries | Where-Object { $_.FullName -match '^lib/(arm64-v8a|x86_64)/.*\.so$' }) {
        $input=$entry.Open(); $buffer=[IO.MemoryStream]::new()
        try { $input.CopyTo($buffer); $bytes=$buffer.ToArray() } finally { $input.Dispose(); $buffer.Dispose() }
        if ($bytes.Length -lt 64 -or $bytes[0] -ne 0x7f -or $bytes[1] -ne 0x45 -or $bytes[4] -ne 2 -or $bytes[5] -ne 1) { throw "Unexpected ELF format: $($entry.FullName)" }
        $offset=[BitConverter]::ToUInt64($bytes,32)
        $size=[BitConverter]::ToUInt16($bytes,54)
        $count=[BitConverter]::ToUInt16($bytes,56)
        $alignments=@()
        for ($index=0; $index -lt $count; $index++) {
            $header=[int]($offset+$index*$size)
            if ([BitConverter]::ToUInt32($bytes,$header) -eq 1) { $alignments+=[BitConverter]::ToUInt64($bytes,$header+48) }
        }
        if ($alignments.Count -eq 0 -or ($alignments | Where-Object { $_ -lt 16384 })) { throw "64-bit native library lacks 16 KiB load alignment: $($entry.FullName)" }
        [pscustomobject]@{library=$entry.FullName; load_segment_alignment=($alignments -join ','); verified=$true}
    }
    $results
} finally { $archive.Dispose() }
