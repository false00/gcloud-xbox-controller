package main

import (
	"flag"
	"fmt"
	"os"
	"strings"
	"syscall"
	"time"
	"unsafe"
)

type xinputGamepad struct {
	Buttons      uint16
	LeftTrigger  uint8
	RightTrigger uint8
	ThumbLX      int16
	ThumbLY      int16
	ThumbRX      int16
	ThumbRY      int16
}

type xinputState struct {
	PacketNumber uint32
	Gamepad      xinputGamepad
}

type xinputVibration struct {
	LeftMotorSpeed  uint16
	RightMotorSpeed uint16
}

var (
	xinputDLL      = syscall.NewLazyDLL("xinput1_4.dll")
	procGetState   = xinputDLL.NewProc("XInputGetState")
	procSetState   = xinputDLL.NewProc("XInputSetState")
	buttonNames    = []struct {
		mask uint16
		name string
	}{
		{0x0001, "UP"},
		{0x0002, "DOWN"},
		{0x0004, "LEFT"},
		{0x0008, "RIGHT"},
		{0x0010, "START"},
		{0x0020, "BACK"},
		{0x0040, "LS"},
		{0x0080, "RS"},
		{0x0100, "LB"},
		{0x0200, "RB"},
		{0x1000, "A"},
		{0x2000, "B"},
		{0x4000, "X"},
		{0x8000, "Y"},
	}
)

func getState(slot uint32) (xinputState, bool) {
	var st xinputState
	ret, _, _ := procGetState.Call(uintptr(slot), uintptr(unsafe.Pointer(&st)))
	return st, ret == 0
}

func setRumble(slot uint32, left, right uint16) bool {
	vib := xinputVibration{LeftMotorSpeed: left, RightMotorSpeed: right}
	ret, _, _ := procSetState.Call(uintptr(slot), uintptr(unsafe.Pointer(&vib)))
	return ret == 0
}

func formatButtons(mask uint16) string {
	var out []string
	for _, b := range buttonNames {
		if mask&b.mask != 0 {
			out = append(out, b.name)
		}
	}
	if len(out) == 0 {
		return "-"
	}
	return strings.Join(out, "+")
}

func main() {
	duration := flag.Int("seconds", 10, "How many seconds to monitor XInput (0 = single snapshot)")
	rumble := flag.Bool("rumble", false, "Send a 500ms rumble pulse to connected controllers")
	rumbleOnA := flag.Bool("rumble-on-a", false, "Send a 400ms full-strength rumble whenever A is pressed")
	flag.Parse()

	found := false
	for slot := uint32(0); slot < 4; slot++ {
		if st, ok := getState(slot); ok {
			found = true
			g := st.Gamepad
			fmt.Printf("Slot %d CONNECTED: pkt=%d btns=[%s] LT=%d RT=%d LX=%d LY=%d RX=%d RY=%d\n",
				slot, st.PacketNumber, formatButtons(g.Buttons),
				g.LeftTrigger, g.RightTrigger, g.ThumbLX, g.ThumbLY, g.ThumbRX, g.ThumbRY)
			if *rumble {
				fmt.Printf("Slot %d: sending 500ms rumble test...\n", slot)
				setRumble(slot, 45000, 35000)
				time.Sleep(500 * time.Millisecond)
				setRumble(slot, 0, 0)
			}
		}
	}
	if !found {
		fmt.Println("No XInput controllers connected (slots 0..3 empty).")
		if *duration <= 0 {
			os.Exit(1)
		}
	}
	if *duration <= 0 {
		return
	}

	fmt.Printf("Monitoring XInput for %d seconds (press controls on G Cloud)...\n", *duration)
	var lastPkt [4]uint32
	var lastButtons [4]uint16
	var wasConnected [4]bool
	var rumbleUntil [4]time.Time
	deadline := time.Now().Add(time.Duration(*duration) * time.Second)
	for time.Now().Before(deadline) {
		now := time.Now()
		for slot := uint32(0); slot < 4; slot++ {
			if !rumbleUntil[slot].IsZero() && now.After(rumbleUntil[slot]) {
				setRumble(slot, 0, 0)
				rumbleUntil[slot] = time.Time{}
			}
			st, ok := getState(slot)
			if ok && !wasConnected[slot] {
				wasConnected[slot] = true
				lastPkt[slot] = st.PacketNumber
				lastButtons[slot] = st.Gamepad.Buttons
				fmt.Printf("[+] Slot %d connected!\n", slot)
			} else if !ok && wasConnected[slot] {
				wasConnected[slot] = false
				fmt.Printf("[-] Slot %d disconnected.\n", slot)
			}
			if ok && st.PacketNumber != lastPkt[slot] {
				lastPkt[slot] = st.PacketNumber
				g := st.Gamepad
				if *rumbleOnA && (g.Buttons&0x1000) != 0 && (lastButtons[slot]&0x1000) == 0 {
					fmt.Printf("Slot %d: A pressed -> sending 400ms FULL rumble!\n", slot)
					setRumble(slot, 65535, 65535)
					rumbleUntil[slot] = now.Add(400 * time.Millisecond)
				}
				lastButtons[slot] = g.Buttons
				fmt.Printf("Slot %d pkt=%d btns=[%s] LT=%3d RT=%3d LX=%6d LY=%6d RX=%6d RY=%6d\n",
					slot, st.PacketNumber, formatButtons(g.Buttons),
					g.LeftTrigger, g.RightTrigger, g.ThumbLX, g.ThumbLY, g.ThumbRX, g.ThumbRY)
			}
		}
		time.Sleep(10 * time.Millisecond)
	}
	for slot := uint32(0); slot < 4; slot++ {
		if !rumbleUntil[slot].IsZero() {
			setRumble(slot, 0, 0)
		}
	}
}
