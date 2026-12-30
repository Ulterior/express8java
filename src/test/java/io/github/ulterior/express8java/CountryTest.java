// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The country of the station that sends a message. */
class CountryTest {
    @ParameterizedTest
    @CsvSource({"CQ LY1H KO24,LY1H", "CQ DX LY1H KO24,LY1H", "CQ 123 LY1H KO24,LY1H", "LY1H DL1ABC -12,DL1ABC", "<...> I8OHQ +03,I8OHQ",
        "OH2BH <PJ4/K1ABC> 73,PJ4/K1ABC", "K1ABC RR73; W9XYZ <KH1/KH7Z> -08,KH1/KH7Z", "TU; W9XYZ G1ABC R 579 MA,G1ABC", "DE LY1H KO24,LY1H",
        "CQ <...> KO24,", "LY1H <...> RR73,", "TNX BOB 73 GL,", "'',"})
    void sender(String message, String sender) { assertEquals(sender, Countries.senderOf(message).orElse(null)); }

    @ParameterizedTest
    @CsvSource({"LY1H/P,Lithuania", "KH6/LY1H,Hawaii", "LY1H/QRP,Lithuania", "W1MA/1MA,United States", "UA9ABC,Asiatic Russia", "IT9ABC,Sicily", "KG4AA,Guantanamo Bay",
        "KG4ABC,United States", "4U1UN,United Nations HQ", "LY1H/MM,", "Q1ABC,"})
    void country(String callsign, String country) throws IOException {
        assertEquals(country, Countries.read(Path.of("cty.dat")).find(callsign).map(Country::name).orElse(null));
    }

    @Test
    void prefixesThatDifferFromTheirCountry() {
        Countries small = new Countries("Somewhere:  15:  29:  EU:   10.50:   20.25:    3.5:  *S1:\n    S1,=S1ABC(7)[8]<-1.5/-30.0>{NA}~-2.0~,S2[50];\n");
        assertEquals(new Country("Somewhere", "S1", "EU", 15, 29, 10.5, -20.25, -3.5, true), small.find("S1AB").orElseThrow());
        assertEquals(new Country("Somewhere", "S1", "EU", 15, 50, 10.5, -20.25, -3.5, true), small.find("S2AB").orElseThrow());
        assertEquals(new Country("Somewhere", "S1", "NA", 7, 8, -1.5, 30, 2, true), small.find("S1ABC").orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> new Countries("some other text"));
    }
}
