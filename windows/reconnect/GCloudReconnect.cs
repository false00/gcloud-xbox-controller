using System;
using System.Linq;
using System.Threading;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Advertisement;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Foundation;

/**
 * Zero-dependency Windows 11 BLE reconnect helper for Logitech G Cloud (GR0006).
 * Performs a short active BLE scan to resolve the G Cloud's current RPA, then refreshes
 * GATT services (uncached) so Windows' built-in hidbthle/xinputhid driver binds XInput.
 */
class GCloudReconnect {
    static T Wait<T>(IAsyncOperation<T> op) {
        var ev = new ManualResetEventSlim(false);
        op.Completed = (o, s) => ev.Set();
        ev.Wait();
        return op.GetResults();
    }

    static int Main(string[] args) {
        string targetName = "GR0006";
        int timeoutMs = 8000;
        for (int i = 0; i < args.Length; i++) {
            if ((args[i] == "-name" || args[i] == "--name") && i + 1 < args.Length) {
                targetName = args[++i];
            } else if ((args[i] == "-timeout" || args[i] == "--timeout") && i + 1 < args.Length) {
                int sec;
                if (int.TryParse(args[++i], out sec) && sec > 0) timeoutMs = sec * 1000;
            }
        }

        ulong foundAddr = 0;
        BluetoothAddressType foundType = BluetoothAddressType.Random;
        var ev = new ManualResetEventSlim(false);

        var watcher = new BluetoothLEAdvertisementWatcher();
        watcher.ScanningMode = BluetoothLEScanningMode.Active;
        watcher.Received += (s, e) => {
            string name = e.Advertisement.LocalName ?? "";
            bool has1812 = e.Advertisement.ServiceUuids.Any(u => u.ToString("N").StartsWith("00001812"));
            bool nameMatch = name.IndexOf(targetName, StringComparison.OrdinalIgnoreCase) >= 0;
            if (nameMatch || has1812) {
                foundAddr = e.BluetoothAddress;
                foundType = e.BluetoothAddressType;
                ev.Set();
            }
        };

        Console.WriteLine("Scanning for BLE Xbox controller '" + targetName + "'...");
        watcher.Start();
        ev.Wait(timeoutMs);
        watcher.Stop();

        if (foundAddr == 0) {
            Console.Error.WriteLine("No BLE HID advertisement found within " + (timeoutMs / 1000) + "s. Ensure 'G Cloud Xbox Pad' is open on your G Cloud.");
            return 1;
        }

        Console.WriteLine(string.Format("Found {0:X12} ({1}). Refreshing GATT services...", foundAddr, foundType));
        var dev = Wait(BluetoothLEDevice.FromBluetoothAddressAsync(foundAddr, foundType));
        if (dev == null) {
            Console.Error.WriteLine("Failed to open BluetoothLEDevice handle.");
            return 2;
        }

        var res = Wait(dev.GetGattServicesAsync(BluetoothCacheMode.Uncached));
        bool hasHid = false;
        foreach (var svc in res.Services) {
            if (svc.Uuid.ToString("D").Equals("00001812-0000-1000-8000-00805f9b34fb", StringComparison.OrdinalIgnoreCase)) {
                hasHid = true;
            }
            svc.Dispose();
        }
        string devName = dev.Name;
        dev.Dispose();

        if (res.Status == GattCommunicationStatus.Success && hasHid) {
            Console.WriteLine("Connected: " + devName + " (Xbox BLE HID 0x1812 active).");
            return 0;
        }

        Console.Error.WriteLine("GATT refresh status=" + res.Status + ", hasHid=" + hasHid + ". Make sure '" + targetName + "' is paired in Windows Bluetooth settings.");
        return 3;
    }
}
