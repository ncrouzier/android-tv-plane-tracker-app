package tv.overhead.model

/** Readable names for common ICAO type designators and airline prefixes, used when a feed gives only the code. */
object Types {
    val HELICOPTERS = setOf(
        "A109", "A139", "A169", "A189", "AS32", "AS50", "AS55", "AS65", "B06", "B105", "B407", "B412", "B429", "B505",
        "EC20", "EC25", "EC30", "EC35", "EC45", "EC55", "EC75", "H47", "H60", "H64", "LYNX", "R22", "R44", "R66", "S76", "S92",
    )

    private val names = """
        A19N Airbus A319neo|A20N Airbus A320neo|A21N Airbus A321neo|A318 Airbus A318|A319 Airbus A319|A320 Airbus A320
        A321 Airbus A321|A306 Airbus A300-600|A310 Airbus A310|A332 Airbus A330-200|A333 Airbus A330-300|A338 Airbus A330-800neo
        A339 Airbus A330-900neo|A342 Airbus A340-200|A343 Airbus A340-300|A346 Airbus A340-600|A359 Airbus A350-900
        A35K Airbus A350-1000|A388 Airbus A380|A400 Airbus A400M Atlas|BCS1 Airbus A220-100|BCS3 Airbus A220-300
        B37M Boeing 737 MAX 7|B38M Boeing 737 MAX 8|B39M Boeing 737 MAX 9|B733 Boeing 737-300|B734 Boeing 737-400
        B735 Boeing 737-500|B736 Boeing 737-600|B737 Boeing 737-700|B738 Boeing 737-800|B739 Boeing 737-900
        B744 Boeing 747-400|B748 Boeing 747-8|B752 Boeing 757-200|B753 Boeing 757-300|B762 Boeing 767-200|B763 Boeing 767-300
        B764 Boeing 767-400|B772 Boeing 777-200|B77L Boeing 777-200LR|B773 Boeing 777-300|B77W Boeing 777-300ER
        B788 Boeing 787-8|B789 Boeing 787-9|B78X Boeing 787-10|MD11 McDonnell Douglas MD-11
        E170 Embraer E170|E75L Embraer E175|E75S Embraer E175|E190 Embraer E190|E195 Embraer E195|E290 Embraer E190-E2|E295 Embraer E195-E2
        E135 Embraer ERJ-135|E145 Embraer ERJ-145|CRJ2 Bombardier CRJ200|CRJ7 Bombardier CRJ700|CRJ9 Bombardier CRJ900|CRJX Bombardier CRJ1000
        AT45 ATR 42-500|AT46 ATR 42-600|AT72 ATR 72|AT75 ATR 72-500|AT76 ATR 72-600|DH8D Dash 8 Q400|DH8C Dash 8-300|SF34 Saab 340
        C25A Cessna Citation CJ2|C25B Cessna Citation CJ3|C25C Cessna Citation CJ4|C510 Cessna Citation Mustang|C56X Cessna Citation Excel
        C68A Cessna Citation Latitude|C700 Cessna Citation Longitude|C750 Cessna Citation X|CL30 Challenger 300|CL35 Challenger 350
        CL60 Challenger 600|GLEX Global Express|GL5T Global 5000|GL7T Global 7500|GLF4 Gulfstream IV|GLF5 Gulfstream V|GLF6 Gulfstream G650
        F2TH Dassault Falcon 2000|F900 Dassault Falcon 900|FA7X Dassault Falcon 7X|FA8X Dassault Falcon 8X|LJ45 Learjet 45|LJ60 Learjet 60
        E50P Embraer Phenom 100|E55P Embraer Phenom 300|PC12 Pilatus PC-12|PC24 Pilatus PC-24|TBM9 Daher TBM 900|BE20 Beechcraft King Air 200
        B350 Beechcraft King Air 350|BE9L Beechcraft King Air 90|HDJT HondaJet|SF50 Cirrus Vision Jet
        C150 Cessna 150|C152 Cessna 152|C172 Cessna 172|C182 Cessna 182|C206 Cessna 206|C208 Cessna Caravan|P28A Piper PA-28|PA34 Piper Seneca
        SR20 Cirrus SR20|SR22 Cirrus SR22|S22T Cirrus SR22T|DA40 Diamond DA40|DA42 Diamond DA42|BE36 Beechcraft Bonanza
        A109 Leonardo A109|A139 Leonardo AW139|A169 Leonardo AW169|AS50 Airbus H125|B06 Bell 206|B407 Bell 407|EC35 Airbus H135|EC45 Airbus H145
        H60 Sikorsky Black Hawk|H47 Boeing Chinook|R22 Robinson R22|R44 Robinson R44|R66 Robinson R66|S76 Sikorsky S-76|S92 Sikorsky S-92
        A119 Leonardo AW119|A124 Antonov An-124|A140 Antonov An-140|A148 Antonov An-148|A158 Antonov An-158|A225 Antonov An-225|A337 Airbus BelugaXL|A345 Airbus A340-500
        A3ST Airbus Beluga|A748 Hawker Siddeley HS 748|AC90 Rockwell Commander|AJ27 Comac ARJ21|AN12 Antonov An-12|AN24 Antonov An-24|AN26 Antonov An-26|AN28 Antonov An-28
        AS55 Airbus AS355|AS65 Airbus AS365 Dauphin|B190 Beechcraft 1900|B214 Bell 214|B412 Bell 412|BL8 American Champion Decathlon|C210 Cessna 210|C402 Cessna 402|C441 Cessna Conquest
        C560 Cessna Citation V|CT4 PAC CT/4|DH8B Dash 8-200|DHC5 DHC-5 Buffalo|F100 Fokker 100|F16 F-16 Fighting Falcon|F28 Fokker F28|F70 Fokker 70|H25A Hawker Siddeley HS 125|HAWK BAE Hawk
        P32T Piper Lance|P68 Partenavia P.68|PA31 Piper Navajo|PA44 Piper Seminole|PC21 Pilatus PC-21|RV9 Van's RV-9|SONX Sonex|SW3 Swearingen Merlin|SW4 Fairchild Metroliner|TWEN Tecnam P2010
        C130 Lockheed C-130 Hercules|C30J Lockheed C-130J Hercules|C17 Boeing C-17 Globemaster|K35R Boeing KC-135|C5M Lockheed C-5M Galaxy
    """.toTable()

    private val airlines = """
        AAL American Airlines|AAR Asiana Airlines|ACA Air Canada|AFR Air France|AIC Air India|ANA All Nippon Airways|ANZ Air New Zealand
        ASA Alaska Airlines|AUA Austrian Airlines|AVA Avianca|AZU Azul|BAW British Airways|BEL Brussels Airlines|BOX AeroLogic|CAL China Airlines
        CCA Air China|CES China Eastern|CFE BA CityFlyer|CLX Cargolux|CPA Cathay Pacific|CSN China Southern|DAL Delta Air Lines|DLH Lufthansa
        EIN Aer Lingus|EJU easyJet Europe|ELY El Al|ETD Etihad Airways|ETH Ethiopian Airlines|EVA EVA Air|EWG Eurowings|EXS Jet2|EZY easyJet
        FDX FedEx|FFT Frontier Airlines|FIN Finnair|GLO Gol|GTI Atlas Air|HAL Hawaiian Airlines|IBE Iberia|ICE Icelandair|IGO IndiGo|ITY ITA Airways
        JAL Japan Airlines|JBU JetBlue|JST Jetstar|KAL Korean Air|KLM KLM|LOG Loganair|LOT LOT Polish Airlines|MAS Malaysia Airlines|NJE NetJets Europe
        EJA NetJets|NKS Spirit Airlines|PAL Philippine Airlines|QFA Qantas|QTR Qatar Airways|RAM Royal Air Maroc|RJA Royal Jordanian|RYR Ryanair
        SAS SAS|SIA Singapore Airlines|SKW SkyWest Airlines|SVA Saudia|SWA Southwest Airlines|SWR Swiss|TAM LATAM Brasil|TAP TAP Air Portugal
        THA Thai Airways|THY Turkish Airlines|TOM TUI Airways|TRA Transavia|TVF Transavia France|UAE Emirates|UAL United Airlines|UPS UPS Airlines|VIR Virgin Atlantic
        VLG Vueling|VOZ Virgin Australia|WJA WestJet|WZZ Wizz Air|RPA Republic Airways|ENY Envoy Air|EDV Endeavor Air|JIA PSA Airlines
    """.toTable()

    private fun String.toTable() = split('|', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        .associate { it.substringBefore(' ') to it.substringAfter(' ') }

    fun name(type: String?): String? = names[type]

    private val airlineCallsign = Regex("[A-Z]{3}[0-9][0-9A-Z]{0,4}")
    fun isAirlineCallsign(c: String?) = c != null && airlineCallsign.matches(c)
    fun airline(callsign: String?) = if (isAirlineCallsign(callsign)) airlines[callsign!!.take(3)] else null
}
