package view

import (
	"encoding/hex"
	"fmt"
	"strings"

	"blikni/internal/proto"
)

// Bits of the event and status fields (see attiny/sensor/proto.h).
const (
	EvPIR   = 0x01
	EvDIN   = 0x02
	EvTimer = 0x04
	EvBoot  = 0x80

	StPIR    = 0x01
	StDIN    = 0x02
	StTempOK = 0x04
)

// Field is one part of the unencrypted packet.
type Field struct{ Name, Hex, Value, Class string }

// Packet is what the demo on the sensor page shows.
type Packet struct {
	Lang     string
	Report   proto.Report
	Fields   []Field
	Cipher   []string // two blocks of 8 bytes
	Accepted bool
	Verdict  string
}

// NewPacket builds and encrypts a packet for display.
func NewPacket(lang string, r proto.Report, accepted bool, verdict string) Packet {
	p, c := r.Plain(), r.Seal(proto.DemoKey)
	t := texts[lang]
	number := func(v float64, decimals int) string {
		s := fmt.Sprintf("%.*f", decimals, v)
		if lang == "cs" {
			s = strings.Replace(s, ".", ",", 1)
		}
		return s
	}
	f := func(name string, from, to int, value, class string) Field {
		return Field{name, spaced(p[from:to]), value, class}
	}
	var causes []string
	for _, e := range []struct {
		bit  uint8
		name string
	}{{EvPIR, t.Causes[0]}, {EvDIN, t.Causes[1]}, {EvTimer, t.Causes[2]}, {EvBoot, t.Causes[3]}} {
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
		Lang:   lang,
		Report: r,
		Fields: []Field{
			f(t.Fields[0], 0, 4, fmt.Sprint(r.Counter), "bg-brand-600/15"),
			f(t.Fields[1], 4, 5, fmt.Sprint(r.Device), "bg-gray-100"),
			f(t.Fields[2], 5, 6, strings.Join(causes, ", "), "bg-gray-100"),
			f(t.Fields[3], 6, 7, "PIR "+onOff(StPIR)+", DIN "+onOff(StDIN), "bg-gray-100"),
			f(t.Fields[4], 7, 8, number(float64(r.VBat)*0.02, 2)+" V", "bg-gray-100"),
			f(t.Fields[5], 8, 10, number(float64(r.Temp)/10, 1)+" °C", "bg-sky-100"),
			f(t.Fields[6], 10, 12, number(float64(r.Hum)/10, 1)+" %", "bg-sky-100"),
			f(t.Fields[7], 12, 16, t.KeyCheck, "bg-green-100"),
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

// wave returns the SVG path of a square wave for a string of bits.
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

// Start of a bootloader message: end of the preamble and the START symbol 0x4655.
const (
	preambleBits = "101010101010"
	startBits    = "0100011001010101"
)

// pagePaths maps a page key to its address in both languages.
var pagePaths = map[string]struct{ CS, EN string }{
	"home":       {"/", "/en"},
	"start":      {"/jak-zacit", "/en/getting-started"},
	"programmer": {"/programator", "/en/first-flash"},
	"bootloader": {"/bootloader", "/en/bootloader"},
	"app":        {"/aplikace", "/en/app"},
	"blink":      {"/projekty/blikani", "/en/projects/blink"},
	"sensor":     {"/projekty/senzor", "/en/projects/sensor"},
}

func pagePath(lang, page string) string {
	if lang == "en" {
		return pagePaths[page].EN
	}
	return pagePaths[page].CS
}

// menuSection is the menu item highlighted for a page: projects belong to the home page.
func menuSection(page string) string {
	if page == "blink" || page == "sensor" {
		return "home"
	}
	return page
}

type navItem struct{ Page, Label string }

// text holds the strings of the shared parts of a page and of the packet demo.
type text struct {
	Nav                       []navItem
	Start, About, AboutText   string
	PacketPlain, PacketCipher string
	Causes                    [4]string // motion, input, timer, boot
	Fields                    [8]string
	KeyCheck                  string
}

var texts = map[string]text{
	"cs": {
		Nav:          []navItem{{"home", "Projekty"}, {"programmer", "První nahrání"}, {"bootloader", "Bootloader"}, {"app", "Aplikace"}},
		Start:        "Jak začít",
		About:        "O projektu Blikni",
		AboutText:    "Malé programy pro ATtiny84, hlavně pro kroužky techniky. Nic tu neprodáváme. Zdrojové kódy jsou pod licencí MIT, výjimky uvádí soubor NOTICE.md.",
		PacketPlain:  "Co senzor chce říct",
		PacketCipher: "Co je slyšet na 433 MHz",
		Causes:       [4]string{"pohyb", "vstup", "časovač", "start"},
		Fields:       [8]string{"čítač", "zařízení", "důvod", "vstupy", "baterie", "teplota", "vlhkost", "konstanta"},
		KeyCheck:     "kontrola klíče",
	},
	"en": {
		Nav:          []navItem{{"home", "Projects"}, {"programmer", "First flash"}, {"bootloader", "Bootloader"}, {"app", "App"}},
		Start:        "Get started",
		About:        "About Blikni",
		AboutText:    "Small programs for the ATtiny84, mainly for after-school tech clubs. Nothing here is for sale. The source code is under the MIT licence, exceptions are listed in NOTICE.md.",
		PacketPlain:  "What the sensor wants to say",
		PacketCipher: "What goes out on 433 MHz",
		Causes:       [4]string{"motion", "input", "timer", "boot"},
		Fields:       [8]string{"counter", "device", "cause", "inputs", "battery", "temperature", "humidity", "constant"},
		KeyCheck:     "key check",
	},
}

func navClass(on bool) string {
	if on {
		return "text-brand-600 font-bold border-b-2 border-brand-600 pb-0.5"
	}
	return "text-gray-700 hover:text-brand-600 font-bold transition"
}

func langClass(on bool) string {
	if on {
		return "px-1.5 py-0.5 rounded bg-brand-950 text-white"
	}
	return "px-1.5 py-0.5 rounded text-gray-600 hover:text-brand-600"
}
