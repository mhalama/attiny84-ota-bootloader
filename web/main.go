// Blikni: web s malými programy pro ATtiny84, které se do čipu nahrávají telefonem.
package main

import (
	"embed"
	"io/fs"
	"log"
	"net/http"
	"os"
	"strconv"
	"time"

	"github.com/a-h/templ"

	"blikni/internal/proto"
	"blikni/internal/view"
)

//go:embed static
var static embed.FS

func main() {
	addr := os.Getenv("LISTEN_ADDR")
	if addr == "" {
		addr = "127.0.0.1:8082"
	}
	srv := &http.Server{Addr: addr, Handler: routes(), ReadHeaderTimeout: 5 * time.Second}
	log.Printf("poslouchám na http://%s", addr)
	log.Fatal(srv.ListenAndServe())
}

func routes() http.Handler {
	files, err := fs.Sub(static, "static")
	if err != nil {
		log.Fatal(err)
	}
	mux := http.NewServeMux()
	mux.Handle("GET /static/", http.StripPrefix("/static/", http.FileServerFS(files)))
	mux.Handle("GET /{$}", templ.Handler(view.Home()))
	mux.Handle("GET /bootloader", templ.Handler(view.Bootloader()))
	mux.Handle("GET /programator", templ.Handler(view.Programmer()))
	mux.Handle("GET /jak-zacit", templ.Handler(view.Start()))
	mux.Handle("GET /projekty/blikani", templ.Handler(view.Blink()))
	mux.Handle("GET /projekty/senzor", templ.Handler(view.Sensor(firstPacket())))
	mux.Handle("GET /aplikace", templ.Handler(view.App()))
	mux.HandleFunc("POST /projekty/senzor/paket", packet)
	return mux
}

// firstPacket je zpráva, kterou senzor posílá po zapnutí.
func firstPacket() view.Packet {
	return view.NewPacket(proto.Report{
		Counter: 64, Device: 3, Event: view.EvBoot, Status: view.StTempOK,
		VBat: 150, Temp: 215, Hum: 480,
	}, true, "Brána přijala první zprávu od zařízení 3.")
}

// packet simuluje senzor a bránu. Server si nic nepamatuje, poslední přijatý
// paket posílá prohlížeč zpátky ve skrytých polích.
func packet(w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, 4<<10)
	if err := r.ParseForm(); err != nil {
		http.Error(w, "neplatný formulář", http.StatusBadRequest)
		return
	}
	num := func(name string, lo, hi float64) float64 {
		v, err := strconv.ParseFloat(r.PostFormValue(name), 64)
		if err != nil || !(v >= lo) {
			return lo
		}
		return min(v, hi)
	}
	last := proto.Report{
		Counter: uint32(num("last_counter", 0, 1<<31)),
		Device:  3,
		Event:   uint8(num("last_event", 0, 255)),
		Status:  uint8(num("last_status", 0, 7)),
		VBat:    uint8(num("last_vbat", 0, 255)),
		Temp:    int16(num("last_temp", -400, 800)),
		Hum:     uint16(num("last_hum", 0, 1000)),
	}

	var p view.Packet
	if r.PostFormValue("action") == "replay" {
		p = view.NewPacket(last, false, "Brána zprávu zahodila: čítač "+
			strconv.FormatUint(uint64(last.Counter), 10)+" není vyšší než poslední přijatý.")
	} else {
		status := uint8(view.StTempOK)
		if r.PostFormValue("pir") != "" {
			status |= view.StPIR
		}
		if r.PostFormValue("din") != "" {
			status |= view.StDIN
		}
		var event uint8
		if (status^last.Status)&view.StPIR != 0 {
			event |= view.EvPIR
		}
		if (status^last.Status)&view.StDIN != 0 {
			event |= view.EvDIN
		}
		if event == 0 {
			event = view.EvTimer
		}
		next := proto.Report{
			Counter: last.Counter + 1, Device: 3, Event: event, Status: status,
			VBat: uint8(num("vbat", 2.7, 5.1)*50 + 0.5),
			Temp: int16(num("temp", -40, 80) * 10),
			Hum:  uint16(num("hum", 0, 100) * 10),
		}
		p = view.NewPacket(next, true, "Brána zprávu přijala a poslala dál do MQTT.")
	}
	templ.Handler(view.PacketResult(p)).ServeHTTP(w, r)
}
