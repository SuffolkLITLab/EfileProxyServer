package edu.suffolk.litlab.efsp.truefiling;

import gov.niem.niem.domains.jxdm._4.CourtType;
import gov.niem.niem.fips_10_4._2.CountryCodeType;
import gov.niem.niem.iso_4217._2.CurrencyCodeSimpleType;
import gov.niem.niem.niem_core._2.AmountType;
import gov.niem.niem.niem_core._2.DateType;
import gov.niem.niem.niem_core._2.EntityType;
import gov.niem.niem.niem_core._2.MeasureType;
import gov.niem.niem.niem_core._2.TextType;
import gov.niem.niem.proxy.xsd._2.Date;
import gov.niem.niem.proxy.xsd._2.Decimal;
import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Marshaller;
import java.io.File;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Optional;
import javax.xml.datatype.DatatypeConfigurationException;
import javax.xml.datatype.DatatypeConstants;
import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;
import javax.xml.namespace.QName;
import oasis.names.specification.ubl.schema.xsd.commonbasiccomponents_2.PaidDateType;
import oasis.names.tc.legalxml_courtfiling.schema.xsd.commontypes_4.CaseFilingType;
import oasis.names.tc.legalxml_courtfiling.schema.xsd.commontypes_4.PersonType;
import oasis.names.tc.legalxml_courtfiling.schema.xsd.commontypes_4.QueryMessageType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Ecf4Helper {
  private static final Logger log = LoggerFactory.getLogger(Ecf4Helper.class);

  static final gov.niem.niem.proxy.xsd._2.ObjectFactory niemProxyObjFac;
  static final gov.niem.niem.niem_core._2.ObjectFactory niemCoreObjFac;
  static final gov.niem.niem.domains.jxdm._4.ObjectFactory jxObjFac;
  static final oasis.names.specification.ubl.schema.xsd.commonbasiccomponents_2.ObjectFactory
      oasisObjFac;
  static final DatatypeFactory datatypeFac;

  /**
   * One of the ways that you can communicate over ECF. For more information, see
   * https://docs.oasis-open.org/legalxml-courtfiling/specs/ecf/v4.01/ecf-v4.01-spec/errata02/os/ecf-v4.01-spec-errata02-os-complete.html#_Toc425241629
   */
  public static final String MDE_PROFILE_CODE =
      "urn:oasis:names:tc:legalxml-courtfiling:schema:xsd:WebServicesMessaging-2.0";

  static {
    niemProxyObjFac = new gov.niem.niem.proxy.xsd._2.ObjectFactory();
    niemCoreObjFac = new gov.niem.niem.niem_core._2.ObjectFactory();
    jxObjFac = new gov.niem.niem.domains.jxdm._4.ObjectFactory();
    oasisObjFac =
        new oasis.names.specification.ubl.schema.xsd.commonbasiccomponents_2.ObjectFactory();
    try {
      datatypeFac = DatatypeFactory.newInstance();
    } catch (DatatypeConfigurationException e) {
      throw new RuntimeException(e);
    }
  }

  /** Creates a date from a java date. Doesn't have time associated with it. */
  public static DateType convertDate(LocalDate date) {
    GregorianCalendar cal = new GregorianCalendar();
    // TODO(#47): DEFAULT TIMEZONE IS WRONG: how should LocalDate +
    // GregorianCalendar operate?
    cal.set(date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth(), 0, 0, 0);

    gov.niem.niem.proxy.xsd._2.Date d = niemProxyObjFac.createDate();
    XMLGregorianCalendar x = datatypeFac.newXMLGregorianCalendar(cal);
    x.setTimezone(DatatypeConstants.FIELD_UNDEFINED);
    d.setValue(x);

    DateType dt = niemCoreObjFac.createDateType();
    dt.setDateRepresentation(niemCoreObjFac.createDate(d));
    return dt;
  }

  /** Creates a date from a java date. Doesn't have time associated with it. */
  public static PaidDateType convertPaidDate(LocalDate date) {
    GregorianCalendar cal = new GregorianCalendar();
    // TODO(#47): DEFAULT TIMEZONE IS WRONG: how should LocalDate +
    // GregorianCalendar operate?
    cal.set(date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth(), 0, 0, 0);

    XMLGregorianCalendar x = datatypeFac.newXMLGregorianCalendar(cal);
    x.setTimezone(DatatypeConstants.FIELD_UNDEFINED);

    var dt = oasisObjFac.createPaidDateType();
    dt.setValue(x);
    return dt;
  }

  public static Date convertSimpleDate(LocalDate date) {
    GregorianCalendar cal = new GregorianCalendar();
    // TODO(#47): DEFAULT TIMEZONE IS WRONG: how should LocalDate +
    // GregorianCalendar operate?
    cal.set(date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth(), 0, 0, 0);

    XMLGregorianCalendar x = datatypeFac.newXMLGregorianCalendar(cal);
    x.setTimezone(DatatypeConstants.FIELD_UNDEFINED);

    var dt = niemProxyObjFac.createDate();
    dt.setValue(x);
    return dt;
  }

  public static LocalDate parseDate(DateType dt) {
    var dateRep = dt.getDateRepresentation().getValue();
    XMLGregorianCalendar d;
    if (dateRep instanceof gov.niem.niem.proxy.xsd._2.Date xsdDate) {
      d = xsdDate.getValue();
    } else if (dateRep instanceof gov.niem.niem.proxy.xsd._2.DateTime xsdDateTime) {
      d = xsdDateTime.getValue();
    } else if (dateRep instanceof gov.niem.niem.proxy.xsd._2.GYear gYear) {
      d = gYear.getValue();
    } else {
      return LocalDate.now();
    }
    return LocalDate.of(d.getYear(), d.getMonth(), d.getDay());
  }

  /** Niem's Boolean type: either true or false. */
  public static gov.niem.niem.proxy.xsd._2.Boolean convertBool(boolean bool) {
    gov.niem.niem.proxy.xsd._2.Boolean val = new gov.niem.niem.proxy.xsd._2.Boolean();
    val.setValue(bool);
    return val;
  }

  public static Optional<String> getNonEmptyText(TextType text) {
    if (text != null && text.getValue() != null && !text.getValue().isBlank()) {
      return Optional.of(text.getValue());
    }
    return Optional.empty();
  }

  /**
   * Converts a Java string to NIEM "Text", a wrapper around the NIEM String.
   *
   * <p>"A data type for a character string"
   */
  public static TextType convertText(String str) {
    TextType tt = niemCoreObjFac.createTextType();
    tt.setValue(str);
    return tt;
  }

  /**
   * Converts a Java string to NIEM's XML String. "A datatype for character strings in XML."
   * Practically, just a xsd:string with the extra SimpleObjectAttributeGroup attributes.
   */
  public static gov.niem.niem.proxy.xsd._2.String convertString(String str) {
    var outStr = niemProxyObjFac.createString();
    outStr.setValue(str);
    return outStr;
  }

  /**
   * @param type will always be in bytes, but this is for backup.
   */
  public static long sizeMeasureAsBytes(MeasureType type) {
    String measureText = ((TextType) type.getMeasureValue().getValue()).getValue();
    long measureNum = Long.parseLong(measureText);
    String measureUnit = type.getMeasureUnitText().getValue();
    if (measureUnit.equalsIgnoreCase("byte")) {
      return measureNum;
    } else if (measureUnit.equalsIgnoreCase("kilobyte") || measureUnit.equals("kB")) {
      return measureNum * 1000;
    } else if (measureUnit.equals("KB") || measureUnit.equals("KiB")) {
      return measureNum * 1024;
    } else if (measureUnit.equals("MB")) {
      return measureNum * 1000 * 1000;
    } else {
      return measureNum;
    }
  }

  public static gov.niem.niem.niem_core._2.IdentificationType convertId(String idStr) {
    var id = niemCoreObjFac.createIdentificationType();
    id.setIdentificationID(convertString(idStr));
    return id;
  }

  public static oasis.names.specification.ubl.schema.xsd.commonbasiccomponents_2.IDType
      convertEcfId(String idStr) {
    var id = oasisObjFac.createIDType();
    id.setValue(idStr);
    return id;
  }

  public static oasis.names.specification.ubl.schema.xsd.commonbasiccomponents_2.InstructionIDType
      convertInstructionId(String idStr) {
    var id = oasisObjFac.createInstructionIDType();
    id.setValue(idStr);
    return id;
  }

  public static gov.niem.niem.niem_core._2.IdentificationType convertId(
      String idStr, String category) {
    var id = niemCoreObjFac.createIdentificationType();
    id.setIdentificationID(convertString(idStr));
    id.setIdentificationCategory(
        niemCoreObjFac.createIdentificationCategoryText(convertText(category)));
    return id;
  }

  public static gov.niem.niem.niem_core._2.IdentificationType convertId(
      String idStr, String category, String sourceText) {
    var id = niemCoreObjFac.createIdentificationType();
    id.setIdentificationID(convertString(idStr));
    id.setIdentificationCategory(
        niemCoreObjFac.createIdentificationCategoryText(convertText(category)));
    id.setIdentificationSourceText(convertText(sourceText));
    return id;
  }

  public static Decimal convertDecimal(BigDecimal deci) {
    Decimal xml = new Decimal();
    xml.setValue(deci);
    return xml;
  }

  /**
   * Convert an int to a BigDecimal to an XML Decimal
   *
   * <p>Weird conversion, but the multiplier on optional services is a Decimal for some reason? "I
   * need 2.3 copies of this sent to my office", lmao.
   *
   * @param val
   * @return
   */
  public static Decimal convertDecimal(int val) {
    return convertDecimal(new BigDecimal(val));
  }

  /** Converts a Java string to a URI. */
  public static gov.niem.niem.proxy.xsd._2.AnyURI convertUri(String uri) {
    var anyUri = niemProxyObjFac.createAnyURI();
    anyUri.setValue(uri);
    return anyUri;
  }

  public static gov.niem.niem.proxy.xsd._2.Base64Binary convertBase64(final byte[] rawContent) {
    var binaryString = niemProxyObjFac.createBase64Binary();
    // We don't need to encode Base64? For some strange reason, JAXB does it for us.
    // See https://stackoverflow.com/a/7224025
    // binaryString.setValue(Base64.getEncoder().encode(rawContent));
    binaryString.setValue(rawContent);
    return binaryString;
  }

  public static CourtType convertCourtType(String courtId) {
    CourtType court = jxObjFac.createCourtType();
    court.setOrganizationIdentification(Ecf4Helper.convertId(courtId));
    return court;
  }

  public static String amountToString(AmountType amt) {
    if (amt == null) {
      return "";
    }
    var currencyCode = amt.getCurrencyCode();
    String valStr = amt.getValue().toString();
    if (currencyCode == null) {
      return valStr;
    }
    // TODO(brycew): more internationalization
    if (currencyCode.equals(CurrencyCodeSimpleType.USD)) {
      return "$" + valStr;
    } else {
      return valStr + " " + currencyCode.toString();
    }
  }

  public static String amountToString(
      oasis.names.specification.ubl.schema.xsd.commonbasiccomponents_2.AmountType amt) {
    if (amt == null) {
      return "";
    }
    var currencyCode = amt.getCurrencyID();
    String valStr = amt.getValue().toString();
    if (currencyCode == null) {
      return valStr;
    }
    // TODO(brycew): more internationalization
    if (currencyCode.equals(CurrencyCodeSimpleType.USD)) {
      return "$" + valStr;
    } else {
      return valStr + " " + currencyCode.toString();
    }
  }

  /**
   * Converts any XML annotated object (from CXF) to a string. Useful for debugging. Doesn't throw,
   * but does return the string of the exception instead.
   *
   * @param  <T> the type of object being passed in
   * @param toXml The object to do things with
   * @return the XML string to do what you want with
   */
  public static <T> String objectToXmlStrOrError(T toXml, Class<T> toXmlClazz) {
    try {
      return objectToXmlStr(toXml, toXmlClazz);
    } catch (JAXBException | NullPointerException ex) {
      return ex.toString() + "(original obj was : " + toXml.toString() + ")";
    }
  }

  /**
   * Converts any XML annotated object (from CXF) to a string. Useful for testing. Will throw an
   * exception if there's a JAXB error.
   *
   * @param  <T> the type of object being passed in
   * @param toXml The object to do things with
   * @return the XML string to do what you want with
   */
  public static <T> String objectToXmlStr(T toXml, Class<T> toXmlClazz) throws JAXBException {
    JAXBContext jaxContext =
        JAXBContext.newInstance(
            toXmlClazz,
            gov.niem.niem.niem_core._2.ObjectFactory.class,
            gov.niem.niem.structures._2.ObjectFactory.class,
            oasis.names.tc.legalxml_courtfiling.schema.xsd.corefilingmessage_4.ObjectFactory.class,
            oasis.names.tc.legalxml_courtfiling.schema.xsd.commontypes_4.ObjectFactory.class
            /* ecfv5.https.docs_oasis_open_org.legalxml_courtfiling.ns.v5_0.ecf.ObjectFactory.class,
            ecfv5.https.docs_oasis_open_org.legalxml_courtfiling.ns.v5_0.civil.ObjectFactory.class,
            ecfv5.gov.niem.release.niem.niem_core._4.ObjectFactory.class,
            ecfv5.gov.niem.release.niem.domains.jxdm._6.ObjectFactory.class*/ );
    Marshaller mar = jaxContext.createMarshaller();
    mar.setProperty(Marshaller.JAXB_FORMATTED_OUTPUT, true);
    QName qname = new QName("suffolk.test.objectToXml", "objectToXml");
    JAXBElement<T> wrappedRoot = new JAXBElement<T>(qname, toXmlClazz, toXml);
    StringWriter sw = new StringWriter();
    mar.marshal(wrappedRoot, sw);
    return sw.toString();
  }

  /**
   * Converts any XML annotated object (from CXF) to a file. Useful for testing larger XML objects
   * that are unwieldly to print. Will throw an exception if there's a JAXB error.
   *
   * @param  <T> the type of object being passed in
   * @param toXml The object to do things with
   */
  public static <T> void objectToXmlFile(T toXml, Class<T> toXmlClazz, File outfile)
      throws JAXBException {
    JAXBContext jc =
        JAXBContext.newInstance(
            gov.niem.niem.niem_core._2.ObjectFactory.class,
            gov.niem.niem.structures._2.ObjectFactory.class,
            oasis.names.tc.legalxml_courtfiling.schema.xsd.corefilingmessage_4.ObjectFactory.class,
            oasis.names.tc.legalxml_courtfiling.schema.xsd.commontypes_4.ObjectFactory.class);
    Marshaller mar = jc.createMarshaller();
    mar.setProperty(Marshaller.JAXB_FORMATTED_OUTPUT, true);
    QName qname = new QName("suffolk.test.objectToXml", "objectToXml");
    JAXBElement<T> pp = new JAXBElement<T>(qname, toXmlClazz, toXml);
    mar.marshal(pp, outfile);
  }

  /** Turn a given string into a country type. */
  public static CountryCodeType strToCountryCode(String country) {
    CountryCodeType cct = new CountryCodeType();
    cct.setValue(country);
    return cct;
  }

  public static <T extends QueryMessageType> T prep(T newMsg, String courtId, String locationId) {
    EntityType typ = new EntityType();
    var commonObjFac =
        new oasis.names.tc.legalxml_courtfiling.schema.xsd.commontypes_4.ObjectFactory();
    JAXBElement<PersonType> elem2 = commonObjFac.createEntityPerson(new PersonType());
    typ.setEntityRepresentation(elem2);
    newMsg.setQuerySubmitter(typ);
    newMsg.setCaseCourt(Ecf4Helper.convertCourtType(courtId));
    // Example in the ECF4 docs is "https://filingreviewmde.com", which matches best to
    // EXTERNAL_URL.
    // Doesn't seem to be used by Tyler however.
    newMsg.setSendingMDELocationID(Ecf4Helper.convertId(locationId));
    newMsg.setSendingMDEProfileCode(MDE_PROFILE_CODE);
    return newMsg;
  }

  public record Error(String code, String text) {}

  /**
   * Returns the error type on errors from the ECF side of the API. They work the same as the Tyler
   * ones.
   */
  public static Optional<Error> checkError(
      oasis.names.tc.legalxml_courtfiling.schema.xsd.commontypes_4.ErrorType error) {
    var errCode = error.getErrorCode();
    if (errCode != null && !errCode.getValue().equals("0")) {
      log.error("Error!: {}: {}", errCode.getValue(), error.getErrorText().getValue());
      return Optional.of(new Error(errCode.getValue(), error.getErrorText().getValue()));
    }
    return Optional.empty();
  }

  public static List<Error> checkErrors(
      List<oasis.names.tc.legalxml_courtfiling.schema.xsd.commontypes_4.ErrorType> errors) {
    return errors.stream().flatMap(err -> checkError(err).stream()).toList();
  }

  public static void setupReplys(CaseFilingType reply, String locationId) {
    reply.setSendingMDELocationID(Ecf4Helper.convertId(locationId));
    reply.setSendingMDEProfileCode(MDE_PROFILE_CODE);
  }
}
