# To-do ChargerCheck Local

De nummers verwijzen naar de voorstellen uit de chat. Status: open, tenzij afgevinkt.

## Fouten en verbeteringen (open)

- [x] **Logboek ververst niet na het kiezen van een lader.**
  De wijziging wordt bewaard, maar `LogPage.update()` bouwt de lijst enkel opnieuw op als aantal, dag of maand
  wijzigt. Lijst vernieuwen na een wijziging in `SessionDialog`, en controleren in de emulator.
- [x] **Laderherkenning verbeteren.**
  - Vergelijkt nu het gemiddelde vermogen van een hele beurt met dat van de eerste minuut van een nieuwe beurt.
    Beter: het vermogen bij hetzelfde batterijpercentage, uit de laadcurve.
  - Geen poging vanaf 80 %.
  - In de lijst tonen of de lader gekozen of vermoed is, en eerdere beurten zonder lader achteraf herkennen.
- [x] **Capaciteit: verschil tussen geteld en ladingsteller (13T Pro).**
  Eenheid, teken en grootte van de stroom kloppen (31/12/2026: ruw -6980000 bij +6980 mA). Het toestel meldt
  1537 cycli en ongeveer 3753 mAh (75 %), dus veel slijtage is aannemelijk. Geteld in het logboek: 32 tot 36 mAh
  per %, tegenover 37,5 volgens de teller; van 80 naar 100 % juist 65. Het percentage loopt dus niet gelijk met
  de lading. Capaciteit daarom enkel uit een beurt van laag naar vol halen, en gedeeltelijke beurten minder
  laten meetellen. De ladingsteller aan begin en einde van elke beurt mee bewaren.
- [x] **Lader meten: wachten tot het vermogen stabiel is.**
  Op de 13T Pro duurt het 40 tot 45 s voor het vermogen vlak loopt; de meting begint nu al na 5 s en valt te
  laag uit. Starten zodra het vermogen 10 s vlak is, met een maximum van 90 s.
- [x] **Lader meten met het scherm uit.**
  Vermoeden van de gebruiker (13T Pro): laadt veel sneller met het scherm uit. Dimmen volstaat dan niet.
  Meting via de logservice laten lopen, scherm laten uitzetten, geluid of trilling als ze klaar is.
  Bij elke meting en in de laadcurve bewaren of het scherm aan of uit was, en het verschil tonen.
- [x] **Laderherkenning zonder invoergegevens.**
  De 13T Pro geeft geen maximale invoer door, dus enkel stekkertype en vermogen blijven over. Pas vergelijken als
  het vermogen stabiel is, niet na 60 s vanaf het aansluiten.

## Analyses (open)

Uitgangspunt van de gebruiker: zoveel mogelijk uit het logboek halen, zonder dat hij zelf tests moet uitvoeren.

- [x] 167 Scherm aan tegenover uit per laadbeurt, met het verschil in watt
- [x] 168 Capaciteit uit het ontladen, als controle op de capaciteitstest
- [x] 169 Vervangadvies, met wat een nieuwe batterij aan uren oplevert
- [x] 170 Plotse sprongen in het percentage herkennen
- [x] 172 Wifi en mobiel netwerk in het logboek
  - Permissie `ACCESS_NETWORK_STATE`; netwerkwissels via een callback in de logservice, niet pollen.
  - Enkel het soort netwerk bewaren (wifi, mobiel, geen), geen netwerknaam en geen locatie.
  - Verbruik per soort netwerk, apart voor scherm aan en uit, met zekerheid erbij: het zijn verbanden, geen bewijs.

## Live grafieken (open)

Eén grafiekkaart op Live waarin je van grafiek wisselt, niet alles onder elkaar.

- [x] 151 Temperatuur over de tijd, met zones op 40 en 45 °C
- [x] 152 Batterijniveau met voorspelling: stippellijn tot 80 %, 100 % of leeg
- [x] 153 Huidige laadcurve over je gemiddelde curve (vraagt enkele beurten in het logboek)
- [x] 154 Deze beurt live over een eerdere beurt met een andere lader (idem)
- [x] 157 Wattmeter met naald en een streepje op de piek
- [x] 159 Ring rond het percentage: kleur volgens snelheid, resterende tijd in het midden
- [x] 166 Volledig scherm, liggend, met grote cijfers

## Updateknop

- [x] **Updateknop** (gekozen: A, met internetpermissie)
  - Vergelijkt de eigen versie met de nieuwste release van `davyjoos-cmyk/chargercheck-local`,
    downloadt de APK en opent de installatie.
  - Enkel verbinding met GitHub als de gebruiker op de knop tikt.
  - Permissies: `INTERNET` en `REQUEST_INSTALL_PACKAGES`.

## Meten

- [x] 41 Interne weerstand van de batterij schatten
- [x] 44 Tijd tot 80 % naast tijd tot vol
- [x] 45 Snelste moment van de laadbeurt tonen
- [x] 47 Verbruik met scherm aan en uit apart (service)
- [x] 48 Nachtverbruik zonder lader (service)
- [x] 50 Meting drie keer herhalen en middelen

## Laders en kabels

- [x] 51 Vaste lijst van laders, kiezen in plaats van typen (eerst: 54, 55 en 56 bouwen hierop)
- [x] 53 Powerbanktest: hoeveel mAh levert hij echt?
- [x] 54 Poorten van een lader vergelijken
- [x] 55 Autolader als eigen categorie
- [x] 56 Beste combinatie van lader en kabel tonen
- [x] 59 Waarschuwen bij vergelijken met te verschillend batterijniveau
- [x] 60 Staafjes in de vergelijking

## Batterijgezondheid

- [x] 62 Gezondheidsscore met uitleg (na 63, 65 en 66: die leveren de gegevens)
- [x] 63 Tijd boven 40 °C per maand
- [x] 65 Diepe ontladingen tellen (service)
- [x] 66 Geleide capaciteitstest van 20 naar 100 %
- [x] 68 Tips op basis van eigen laadgedrag

## Logboek

- [x] 72 Langste, snelste en warmste beurt
- [x] 73 Kalender met laadbeurten
- [x] 74 Temperatuurlijn in de laadcurve
- [x] 76 Meer dan 100 beurten bewaren

## Scherm en gebruik

- [x] 84 Grafiek van 1, 5, 15 of 60 minuten
- [x] 85 Tikken op de grafiek voor de exacte waarde
- [x] 86 Watt en mA samen in een grafiek
- [x] 89 Uitleg per waarde bij aantikken

## Derde ronde

- [x] 91 Lader herkennen aan zijn vingerafdruk
- [x] 92 Uitleg waarom het traag laadt
- [x] 93 Herkennen dat warmte het laden afremt
- [x] 94 Tijdstip waarop 80 % bereikt is
- [x] 95 Batterijniveau na 15 minuten
- [x] 97 Laadritme
- [x] 99 Zekerheid bij elke schatting
- [x] 101 Hoesjestest
- [x] 105 Wifi tegenover mobiele data
- [x] 106 Zaklamptest
- [x] 107 Stekkertest
- [x] 108 Afkoeltest
- [x] 109 Processor onder belasting
- [x] 121 Laadkosten per jaar
- [x] 131 Laadbeurt afspelen
- [x] 132 Jaaroverzicht als afbeelding
- [x] 133 Records
- [x] 146 Onderbrekingen van de logservice tonen
- [x] 150 Zelftest

Alles hierboven zit in versie 1.2.

## Muziek en Bluetooth

- [x] 186 Muziek en Bluetooth in het logboek, per laadbeurt en per nacht
- [x] 187 Nachten met en zonder geluid apart vergelijken, en tonen wat muziek per uur kost
- [x] 188 Eindsignaal van een meting: alleen trillen als er muziek speelt

## Unreal-stijl op alle schermen

Vervangt de aparte showmodus. Eigen shaders op de grafische chip, niet de echte Unreal Engine
(te groot, te traag, app zou herbouwd moeten worden). Geen extra rechten.

Afspraken:
- Schakelaar "Stijl: Gewoon / Unreal"; Gewoon blijft zoals nu.
- Cijfers en lijsten blijven scherp en vlak, alleen de omgeving wordt 3D.
- Beelden vallen stil tijdens "Lader meten" en andere tests.
- Periodes in Unreal-stijl apart markeren in het logboek, want de beelden verbruiken stroom.
- Keuze tussen 30, 60 en 120 beelden per seconde; vanzelf minder als er niets beweegt.

Volgorde (na stap 1 een APK om stijl en verbruik op de 13T Pro te beoordelen):

- [x] 181 Stap 1, basisstijl overal: ruimte met mist en lichtstralen, glas en metaal, gloeiende randen, camera die van tab naar tab beweegt (met 180)
- [x] 182 Stap 2, Live: 3D-batterij als middelpunt, cijfers als zwevend display (met 173 tot 179)
- [x] 183 Stap 3, Batterij: opengewerkte batterij met slijtage en warmte in de lagen
- [x] 184 Stap 3, Testen: testbank waarop lader en kabel oplichten
- [x] 185 Stap 4, Logboek: laadbeurten als lichtgevende 3D-staven op een tijdlijn, gewone lijst eronder

Onderdelen:

- [x] 173 3D-batterij van glas en metaal, draaibaar met de vinger, vloeistof op het echte percentage
- [x] 174 Vloeistof die golft en meeklotst bij kantelen
- [x] 175 Energiestroom: lichtdeeltjes van lader naar batterij, sneller bij meer watt, omgekeerd bij ontladen
- [x] 176 Cockpit: wattmeter als dashboard uit een racegame
- [x] 177 Warmte-effect: gloed van blauw naar oranje en rood volgens de temperatuur
- [x] 178 Korte animatie met energieflits bij het insteken van de lader
- [x] 179 Neongrafieken met gloeiende, vloeiend bewegende lijnen
- [x] 180 Achtergrond met diepte die meebeweegt bij kantelen

## Tekst in gamestijl

- [x] 189 Alle tekst en panelen in gamestijl: eigen lettertypes (Chakra Petch en Orbitron, open licentie in docs/licenties), metalen verloop, gloed, schuine panelen en grote cijfers met 3D-diepte

## Aandachtspunt

47, 48 en 65 meten zonder lader. De service doet dat nu niet; dan zo weinig mogelijk meten
(bv. bij schermwissel en verandering van batterijniveau) en geen wakelock gebruiken.
