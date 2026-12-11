// Package proto je přepis paketu senzoru (attiny/sensor/speck.c a proto.c) do Go,
// aby ukázka na webu počítala totéž co čip.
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

// DemoKey je ukázkový klíč ze zdrojového kódu (testovací vektor Speck64/128).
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

// Report je obsah jednoho paketu.
type Report struct {
	Counter uint32
	Device  uint8
	Event   uint8
	Status  uint8
	VBat    uint8  // po 20 mV
	Temp    int16  // desetiny °C
	Hum     uint16 // desetiny %
}

// Plain vrací nezašifrovaných 16 bajtů, little-endian.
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

// Seal zašifruje paket: dva bloky Speck64/128 zřetězené v režimu CBC.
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
