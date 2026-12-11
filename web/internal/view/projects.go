package view

// Project je jedna položka knihovny. Name a Version odpovídají struktuře
// APPINFO1 ve firmwaru. Nový projekt: přidat sem, vytvořit stránku a routu.
type Project struct {
	Slug, Title, Name, Version, Level, Summary, Parts string
}

var projects = []Project{
	{
		Slug: "blikani", Title: "Blikání", Name: "blink", Version: "1.0",
		Level:   "první pokus",
		Summary: "LED bliká. Změníte jedno číslo, pošlete program znovu a hned vidíte rozdíl.",
		Parts:   "ATtiny84, LED, rezistor, IR přijímač",
	},
	{
		Slug: "senzor", Title: "Senzor pohybu a teploty", Name: "RF433Sensor", Version: "1.0",
		Level:   "pro pokročilé",
		Summary: "Hlídá pohyb, měří teplotu a vlhkost a posílá je šifrovaně rádiem do domácí automatizace.",
		Parts:   "ATtiny84, PIR, DHT22, STX882, IR přijímač, Pico W jako brána",
	},
}
