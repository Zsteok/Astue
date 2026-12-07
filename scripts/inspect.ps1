Get-CimInstance Win32_ComputerSystem | Select-Object Manufacturer,Model
Get-CimInstance Win32_ComputerSystemProduct | Select-Object Name,Version
Get-CimInstance Win32_PhysicalMemoryArray | Select-Object MemoryDevices,MaxCapacity,MaxCapacityEx
Get-CimInstance Win32_PhysicalMemory | Select-Object DeviceLocator,Manufacturer,PartNumber,Capacity,Speed,ConfiguredClockSpeed,SMBIOSMemoryType
Get-Volume | Where-Object DriveLetter | Select-Object DriveLetter,FileSystemLabel,FileSystem,SizeRemaining
if (Get-Command nvidia-smi -ErrorAction SilentlyContinue) {
    nvidia-smi
    nvidia-smi -q -d POWER
} else {
    Write-Host 'nvidia-smi unavailable. Check the NVIDIA driver.'
}

