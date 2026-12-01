package edu.suffolk.litlab.efsp.tyler.ecf4;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ecf4.latest.gov.niem.niem.niem_core._2.IdentificationType;
import ecf4.latest.gov.niem.niem.niem_core._2.ObjectFactory;
import edu.suffolk.litlab.efsp.tyler.Ecf4Helper;
import java.util.List;
import org.junit.jupiter.api.Test;

class PersonCasePartyIdTest {
  private IdentificationType id(String category, String value) {
    var factory = new ObjectFactory();
    var id = factory.createIdentificationType();
    if (category != null) {
      id.setIdentificationCategory(
          factory.createIdentificationCategoryText(Ecf4Helper.convertText(category)));
    }
    id.setIdentificationID(Ecf4Helper.convertString(value));
    return id;
  }

  @Test
  void selectsTheCourtPartyIdRegardlessOfOrder() {
    var court = id("CASEPARTYID", "court");
    var unrelated = id("OTHER", "other");
    assertEquals("court", TylerEcfToReturn.personCasePartyId(List.of(court, unrelated)));
    assertEquals("court", TylerEcfToReturn.personCasePartyId(List.of(unrelated, court)));
    assertEquals(
        "", TylerEcfToReturn.personCasePartyId(List.of(court, id("CASEPARTYID", "different"))));
    assertEquals("", TylerEcfToReturn.personCasePartyId(List.of(unrelated)));
    assertEquals("legacy", TylerEcfToReturn.personCasePartyId(List.of(id(null, "legacy"))));
    assertEquals("legacy", TylerEcfToReturn.personCasePartyId(List.of(id(null, " legacy "))));
    assertEquals("", TylerEcfToReturn.personCasePartyId(List.of(id(null, "   "))));
    assertEquals("", TylerEcfToReturn.personCasePartyId(null));
  }
}
