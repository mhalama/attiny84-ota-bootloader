// Package proto is a Go port of the sensor packet (attiny/sensor/speck.c and proto.c),
// so that the demo on the website computes the same thing as the chip.
package proto

import (
	"encoding/binary"
	"math/bits"
)

const (
	Len   = 16
	Magic = 0xA55A5AA5

	rounds = 27
)

// DemoKey is the sample key from the source code (the Speck64/128 test vector).
var DemoKey = [4]uint32{0x03020100, 0x0b0a0908, 0x13121110, 0x1b1a1918}

func encrypt(key [4]uint32, x, y uint32) (uint32, uint32) {
	k, l := key[0], [3]uint32{key[1], key[2], key[3]}
	for i := 0; i < rounds; i++ {
		x = (bits.RotateLeft32(x, -8) + y) ^ k
		y = bits.RotateLeft32(y, 3) ^ x
		j := i % 3
		l[j] = (k + bits.RotateLeft32(l[j], -8)) ^ uint32(i)
		k = bits.RotateLeft32(k, 3) ^ l[j]
	}
	return x, y
}

// Report is the content of one packet.
type Report struct {
	Counter uint32
	Device  uint8
	Event   uint8
	Status  uint8
	VBat    uint8  // in 20 mV steps
	Temp    int16  // tenths of °C
	Hum     uint16 // tenths of %
}

// Plain returns the 16 unencrypted bytes, little-endian.
func (r Report) Plain() [Len]byte {
	var p [Len]byte
	le := binary.LittleEndian
	le.PutUint32(p[0:], r.Counter)
	p[4], p[5], p[6], p[7] = r.Device, r.Event, r.Status, r.VBat
	le.PutUint16(p[8:], uint16(r.Temp))
	le.PutUint16(p[10:], r.Hum)
	le.PutUint32(p[12:], Magic)
	return p
}

// Seal encrypts the packet: two Speck64/128 blocks chained in CBC mode.
func (r Report) Seal(key [4]uint32) [Len]byte {
	p := r.Plain()
	le := binary.LittleEndian
	x1, y1 := encrypt(key, le.Uint32(p[0:]), le.Uint32(p[4:]))
	x2, y2 := encrypt(key, le.Uint32(p[8:])^x1, le.Uint32(p[12:])^y1)
	var c [Len]byte
	le.PutUint32(c[0:], x1)
	le.PutUint32(c[4:], y1)
	le.PutUint32(c[8:], x2)
	le.PutUint32(c[12:], y2)
	return c
}
