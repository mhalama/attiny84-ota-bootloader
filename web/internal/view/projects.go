package view

// Project is one item of the library. Name and Version match the APPINFO1
// structure in the firmware. A new project: add it here in both languages,
// create its pages and add them to pagePaths and the routes.
type Project struct {
	Page, Title, Name, Version, Level, Summary, Parts string
}

var projects = map[string][]Project{
	"cs": {
		{
			Page: "blink", Title: "Blikání", Name: "blink", Version: "1.0",
			Level:   "první pokus",
			Summary: "LED bliká. Změníte jedno číslo, pošlete program znovu a hned vidíte rozdíl.",
			Parts:   "ATtiny84, LED, rezistor, IR přijímač",
		},
		{
			Page: "sensor", Title: "Senzor pohybu a teploty", Name: "RF433Sensor", Version: "1.0",
			Level:   "pro pokročilé",
			Summary: "Hlídá pohyb, měří teplotu a vlhkost a posílá je šifrovaně rádiem do domácí automatizace.",
			Parts:   "ATtiny84, PIR, DHT22, STX882, IR přijímač, Pico W jako brána",
		},
	},
	"en": {
		{
			Page: "blink", Title: "Blink", Name: "blink", Version: "1.0",
			Level:   "first try",
			Summary: "An LED blinks. Change one number, send the program again and see the difference right away.",
			Parts:   "ATtiny84, LED, resistor, IR receiver",
		},
		{
			Page: "sensor", Title: "Motion and temperature sensor", Name: "RF433Sensor", Version: "1.0",
			Level:   "advanced",
			Summary: "Watches for motion, measures temperature and humidity and sends them encrypted by radio to your home automation.",
			Parts:   "ATtiny84, PIR, DHT22, STX882, IR receiver, Pico W as a gateway",
		},
	},
}
