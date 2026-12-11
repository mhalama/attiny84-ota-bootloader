package view

import (
	"encoding/hex"
	"fmt"
	"strings"

	"blikni/internal/proto"
)

// Bity polí event a status (viz attiny/sensor/proto.h).
const (
	EvPIR   = 0x01
	EvDIN   = 0x02
	EvTimer = 0x04
	EvBoot  = 0x80

	StPIR    = 0x01
	StDIN    = 0x02
	StTempOK = 0x04
)

// Field je jeden úsek nezašifrovaného paketu.
type Field struct{ Name, Hex, Value, Class string }

// Packet je to, co ukázka na stránce senzoru zobrazuje.
type Packet struct {
	Report   proto.Report
	Fields   []Field
	Cipher   []string // dva bloky po 8 bajtech
	Accepted bool
	Verdict  string
}

// NewPacket sestaví a zašifruje paket pro zobrazení.
func NewPacket(r proto.Report, accepted bool, verdict string) Packet {
	p, c := r.Plain(), r.Seal(proto.DemoKey)
	f := func(name string, from, to int, value, class string) Field {
		return Field{name, spaced(p[from:to]), value, class}
	}
	var causes []string
	for _, e := range []struct {
		bit  uint8
		name string
	}{{EvPIR, "pohyb"}, {EvDIN, "vstup"}, {EvTimer, "časovač"}, {EvBoot, "start"}} {
		if r.Event&e.bit != 0 {
			causes = append(causes, e.name)
		}
	}
	onOff := func(bit uint8) string {
		if r.Status&bit != 0 {
			return "1"
		}
		return "0"
	}
	return Packet{
		Report: r,
		Fields: []Field{
			f("čítač", 0, 4, fmt.Sprint(r.Counter), "bg-brand-600/15"),
			f("zařízení", 4, 5, fmt.Sprint(r.Device), "bg-gray-100"),
			f("důvod", 5, 6, strings.Join(causes, ", "), "bg-gray-100"),
			f("vstupy", 6, 7, "PIR "+onOff(StPIR)+", DIN "+onOff(StDIN), "bg-gray-100"),
			f("baterie", 7, 8, czech(float64(r.VBat)*0.02, 2)+" V", "bg-gray-100"),
			f("teplota", 8, 10, czech(float64(r.Temp)/10, 1)+" °C", "bg-sky-100"),
			f("vlhkost", 10, 12, czech(float64(r.Hum)/10, 1)+" %", "bg-sky-100"),
			f("konstanta", 12, 16, "kontrola klíče", "bg-green-100"),
		},
		Cipher:   []string{spaced(c[:8]), spaced(c[8:])},
		Accepted: accepted,
		Verdict:  verdict,
	}
}

func spaced(b []byte) string {
	parts := make([]string, len(b))
	for i := range b {
		parts[i] = hex.EncodeToString(b[i : i+1])
	}
	return strings.ToUpper(strings.Join(parts, " "))
}

func czech(v float64, decimals int) string {
	return strings.Replace(fmt.Sprintf("%.*f", decimals, v), ".", ",", 1)
}

// wave vrátí SVG cestu obdélníkového průběhu pro řetězec bitů.
func wave(bits string, step, high, low int) string {
	var b strings.Builder
	for i, bit := range bits {
		y := low
		if bit == '1' {
			y = high
		}
		if i == 0 {
			fmt.Fprintf(&b, "M0 %d", y)
		} else {
			fmt.Fprintf(&b, "V%d", y)
		}
		fmt.Fprintf(&b, "H%d", (i+1)*step)
	}
	return b.String()
}

// Začátek zprávy pro bootloader: konec preambule a START symbol 0x4655.
const (
	preambleBits = "101010101010"
	startBits    = "0100011001010101"
)

type navItem struct{ Key, Href, Label string }

var navItems = []navItem{
	{"projekty", "/", "Projekty"},
	{"programator", "/programator", "První nahrání"},
	{"bootloader", "/bootloader", "Bootloader"},
	{"aplikace", "/aplikace", "Aplikace"},
}

func navClass(on bool) string {
	if on {
		return "text-brand-600 font-bold border-b-2 border-brand-600 pb-0.5"
	}
	return "text-gray-700 hover:text-brand-600 font-bold transition"
}
