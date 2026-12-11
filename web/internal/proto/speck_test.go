package proto

import (
	"encoding/hex"
	"testing"
)

// Speck64/128 test vector from the paper by the authors of the cipher.
func TestSpeckVector(t *testing.T) {
	x, y := encrypt(DemoKey, 0x3b726574, 0x7475432d)
	if x != 0x8c6fa548 || y != 0x454e028b {
		t.Fatalf("%08x %08x", x, y)
	}
}

// The expected output was produced by the firmware code (attiny/sensor/proto.c) built with gcc.
func TestSealMatchesFirmware(t *testing.T) {
	r := Report{Counter: 1234, Device: 3, Event: 1, Status: 5, VBat: 150, Temp: -101, Hum: 652}
	c := r.Seal(DemoKey)
	if got := hex.EncodeToString(c[:]); got != "2bedd3fb184067d59790a31f377bd1b4" {
		t.Fatal(got)
	}
}
