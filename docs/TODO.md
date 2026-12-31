# To-do ChargerCheck Local

## Open

- [ ] **Updateknop**: controleert of er een nieuwe versie is en laat die downloaden en installeren.
  - Bron: de nieuwste release van `davyjoos-cmyk/chargercheck-local` op GitHub.
  - Nog te kiezen, want de app heeft nu bewust geen internettoegang:
    - A. Internetpermissie toevoegen; enkel contact met GitHub als je op de knop tikt.
      Voor installeren vanuit de app is ook `REQUEST_INSTALL_PACKAGES` nodig.
    - B. Zonder internetpermissie: de knop toont je versie en opent de releasepagina in de browser.
