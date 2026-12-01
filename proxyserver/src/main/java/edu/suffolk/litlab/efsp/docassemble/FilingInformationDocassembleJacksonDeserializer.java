package edu.suffolk.litlab.efsp.docassemble;

import static edu.suffolk.litlab.efsp.utils.JsonHelpers.getNumberMember;
import static edu.suffolk.litlab.efsp.utils.JsonHelpers.getStringDefault;
import static edu.suffolk.litlab.efsp.utils.JsonHelpers.getStringMember;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.node.NullNode;
import com.hubspot.algebra.Result;
import edu.suffolk.litlab.efsp.ecfcodes.CodesParser;
import edu.suffolk.litlab.efsp.ecfcodes.CodesParser.AttorneyError;
import edu.suffolk.litlab.efsp.ecfcodes.CodesParser.NoMultipleAttorneys;
import edu.suffolk.litlab.efsp.ecfcodes.CodesParser.RequiredAttorneys;
import edu.suffolk.litlab.efsp.ecfcodes.NameAndCode;
import edu.suffolk.litlab.efsp.model.CaseServiceContact;
import edu.suffolk.litlab.efsp.model.EmailTemplates;
import edu.suffolk.litlab.efsp.model.FilingDoc;
import edu.suffolk.litlab.efsp.model.FilingInformation;
import edu.suffolk.litlab.efsp.model.LowerCourtInfo;
import edu.suffolk.litlab.efsp.model.PartyId;
import edu.suffolk.litlab.efsp.model.Person;
import edu.suffolk.litlab.efsp.tyler.TylerEnv;
import edu.suffolk.litlab.efsp.utils.FilingError;
import edu.suffolk.litlab.efsp.utils.InfoCollector;
import edu.suffolk.litlab.efsp.utils.InterviewVariable;
import edu.suffolk.litlab.efsp.utils.JsonHelpers;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class FilingInformationDocassembleJacksonDeserializer
    extends StdDeserializer<FilingInformation> {
  private static Logger log =
      LoggerFactory.getLogger(FilingInformationDocassembleJacksonDeserializer.class);

  private static final long serialVersionUID = 1L;
  private final InfoCollector classCollector;
  private final CodesParser parser;

  /** If Tyler is setup on this server, this is the env we're submitting to. */
  private final TylerEnv tylerEnv;

  public FilingInformationDocassembleJacksonDeserializer(
      Class<FilingInformation> t, InfoCollector collector, CodesParser parser, TylerEnv env) {
    super(t);
    this.parser = parser;
    this.classCollector = collector;
    this.tylerEnv = env;
  }

  /**
   * @param topObj
   * @param potentialMember
   * @param collector
   * @return
   * @throws FilingError
   */
  private static List<Person> collectPeople(
      JsonNode topObj, String potentialMember, CodesParser parser, InfoCollector collector)
      throws FilingError {
    if (!topObj.has(potentialMember)) {
      return List.of(); // Just an empty list: we don't know if it's required
    }
    Optional<JsonNode> maybePplElements = JsonHelpers.unwrapDAList(topObj.get(potentialMember));
    if (maybePplElements.isEmpty()) {
      throw FilingError.malformedInterview(
          potentialMember + " isn't an List with an array attribute called '.elements'");
    }
    List<Person> people = new ArrayList<>();
    JsonNode peopleElements = maybePplElements.get();
    for (int i = 0; i < peopleElements.size(); i++) {
      JsonNode personJson = peopleElements.get(i);
      collector.pushAttributeStack(potentialMember + "[" + i + "]");
      Result<Person, FilingError> per =
          PersonDocassembleJacksonDeserializer.fromNode(personJson, parser, collector);
      collector.popAttributeStack();
      if (per.isErr()) {
        FilingError ex = per.unwrapErrOrElseThrow();
        log.warn("Person exception: ", ex);
        collector.error(ex);
      }

      people.add(per.unwrapOrElseThrow());
    }
    return List.copyOf(people);
  }

  public FilingInformation fromNode(JsonNode node, InfoCollector collector) throws FilingError {
    if (!node.isObject()) {
      FilingError err = FilingError.malformedInterview("interview isn't a json object");
      collector.error(err);
      throw err;
    }
    FilingInformation entities = new FilingInformation();
    var prevCaseId = extractNullableString(node.get("previous_case_id"));
    var existingCase = parser.existingCase(prevCaseId);
    if (existingCase.isErr()) {
      throw FilingError.malformedInterview(
          "Could not find case from tracking number ("
              + prevCaseId
              + "), tyler error was: "
              + existingCase.expectErr(""));
    }
    entities.setPreviousCase(existingCase.expect(""));
    entities.setCaseDocketNumber(extractNullableString(node.get("docket_number")));
    boolean isFirstIndexedFiling = entities.getPreviousCase().isEmpty();
    boolean isInitialFiling =
        entities.getPreviousCase().isEmpty() && entities.getCaseDocketNumber().isEmpty();

    List<Person> users = collectPeople(node, "users", parser, collector);
    List<Person> otherParties = collectPeople(node, "other_parties", parser, collector);

    var varToPartyId = new HashMap<String, PartyId>();
    var allPartyIds = new HashSet<PartyId>();
    int perIdx = 0;
    for (Person user : users) {
      varToPartyId.put("users[" + perIdx + "]", user.getPartyId());
      varToPartyId.put(user.getPartyId().getIdentificationString(), user.getPartyId());
      allPartyIds.add(user.getPartyId());
      perIdx++;
    }
    perIdx = 0;
    for (Person party : otherParties) {
      varToPartyId.put("other_parties[" + perIdx + "]", party.getPartyId());
      varToPartyId.put(party.getPartyId().getIdentificationString(), party.getPartyId());
      allPartyIds.add(party.getPartyId());
      perIdx++;
    }
    users =
        users.stream()
            .filter(u -> u.getPartyId().isNewInCurrentFiling())
            .collect(Collectors.toUnmodifiableList());
    otherParties =
        otherParties.stream()
            .filter(o -> o.getPartyId().isNewInCurrentFiling())
            .collect(Collectors.toUnmodifiableList());
    if (isFirstIndexedFiling) {
      if (users.isEmpty()) {
        InterviewVariable varExpected =
            new InterviewVariable(
                "users",
                "the side of the matter that current person answering this interview is on (must"
                    + " have is_new=True)",
                "ALPeopleList",
                List.of(),
                Optional.empty());
        collector.addRequired(varExpected);
        throw FilingError.missingRequired(varExpected);
      }
      if (otherParties.isEmpty()) {
        InterviewVariable othersExpected =
            new InterviewVariable(
                "other_parties",
                "the opposite side of the matter, the side that current person answering this"
                    + " interview is not on (must have is_new=True)",
                "ALPeopleList",
                List.of(),
                Optional.empty());
        collector.addOptional(othersExpected);
      }
      JsonNode prefLang = node.get("user_preferred_language");
      if (prefLang != null && prefLang.isTextual()) {
        users.get(0).setLanguage(prefLang.asText());
      }

      Optional<String> userEmail = Optional.empty();
      if (users.size() > 0) {
        userEmail = users.get(0).getContactInfo().getEmail();
      }
      if (userEmail.isEmpty() || userEmail.orElse("").isBlank()) {
        var allowAnon = node.get("allow_anon_user");
        if (allowAnon == null || !allowAnon.asBoolean()) {
          InterviewVariable var =
              new InterviewVariable(
                  "users[0].email",
                  "Email is required for at least one user",
                  "text",
                  List.of(),
                  Optional.empty());
          collector.addRequired(var);
        }
      }
    }

    boolean userStartedCase = true;
    JsonNode startedCaseJson = node.get("user_started_case");
    if (startedCaseJson != null && startedCaseJson.isBoolean()) {
      userStartedCase = startedCaseJson.asBoolean();
    } else {
      JsonNode roleJson = node.get("user_role");
      if (roleJson != null && roleJson.isTextual()) {
        userStartedCase = roleJson.asText("").equalsIgnoreCase("plaintiff");
      } else {
        InterviewVariable var =
            collector.requestVar(
                "user_started_case",
                "True if the user is the plaintiff or petitioner",
                "boolean",
                List.of("true", "false"),
                Optional.empty());
        collector.addRequired(var);
      }
    }

    // TODO(brycew-later): plaintiff and petitioners are both defined.
    // Typical role might have the difference, take which is available
    // TODO(#60): better way to get the parties types?
    // TODO(brycew-later): make the party types use the SALI standard
    if (userStartedCase) {
      entities.setNewPlaintiffs(users);
      entities.setNewDefendants(otherParties);
    } else {
      entities.setNewDefendants(users);
      entities.setNewPlaintiffs(otherParties);
    }

    entities.setAttorneyIds(extractAttorneyIds(node.get("attorney_ids")));
    var attyMapRes =
        parser.vetPartyAttorneyMap(
            extractPartyAttorneyMap(node.get("party_to_attorneys"), varToPartyId),
            allPartyIds,
            entities.getAttorneyIds());
    entities.setPartyAttorneyMap(
        unwrapAtty(attyMapRes, "party_to_attorneys", collector).orElse(Map.of()));

    entities.setServiceContacts(
        extractServiceContacts(node.get("service_contacts"), varToPartyId, collector));
    entities.setLowerCourtInfo(extractLowerCourt(node, collector));

    JsonNode categoryNode = node.get("efile_case_category");
    Optional<String> categoryCodeStr =
        entities
            .getPreviousCase()
            .map(c -> c.caseCategory().code())
            .or(
                () -> {
                  if (categoryNode != null && !categoryNode.isNull() && categoryNode.isTextual()) {
                    log.info("Using case category from JSON input: {}", categoryNode.asText());
                    return Optional.of(categoryNode.asText());
                  }
                  return Optional.empty();
                });
    var varCaseCat =
        collector
            .varBuilder()
            .name("efile_case_category")
            .description("The top-level case category")
            .currentVal(categoryCodeStr);
    log.info("Finding case category: {}", categoryCodeStr);
    if (categoryCodeStr.isPresent()) {
      var res = parser.vetCaseCat(categoryCodeStr.get());
      res.ifOk(
          code -> {
            log.info("Setting case category code of {}", code);
            entities.setCaseCategoryCode(code);
          });
      if (res.isErr()) {
        log.info("Failed to find case category: {}", categoryCodeStr.get());
        var variable = collector.addCodeError(res.expectErr("checked err above"), varCaseCat);
        // Foundational error: Category is sorely needed
        throw FilingError.wrongValue(variable);
      }
    } else if (isFirstIndexedFiling) {
      log.info("No case category?: {}", categoryCodeStr);
      // TODO: show the options?
      InterviewVariable var = varCaseCat.build();
      collector.addRequired(var);
    }

    JsonNode typeNode = node.get("efile_case_type");
    Optional<String> typeNameStr =
        entities
            .getPreviousCase()
            .map(c -> c.caseType().code())
            .or(
                () -> {
                  if (typeNode != null && !typeNode.isNull() && typeNode.isTextual()) {
                    log.info("Using case type from JSON input: {}", typeNode.asText());
                    return Optional.of(typeNode.asText());
                  }
                  return Optional.empty();
                });
    var varCaseBuilder =
        collector.varBuilder().name("efile_case_type").description("").currentVal(typeNameStr);
    if (typeNameStr.isPresent()) {
      var res =
          parser.vetCaseType(typeNameStr.get(), entities.getCaseCategoryCode(), isInitialFiling);
      res.ifOk(
          code -> {
            entities.setCaseTypeCode(code);
          });
      if (res.isErr()) {
        collector.addCodeError(res.expectErr(""), varCaseBuilder);
      }
    } else if (isFirstIndexedFiling) {
      InterviewVariable var = collector.requestVar("efile_case_type", "", "text");
      collector.addRequired(var);
    }

    JsonNode subtype = node.get("efile_case_subtype");
    if (subtype != null && subtype.isTextual()) {
      var res = parser.vetSubType(subtype.asText(), entities.getCaseTypeCode());
      res.ifOk(
          code -> {
            entities.setCaseSubtypeCode(code);
          });
      if (res.isErr()) {
        var err = res.expectErr("");
        InterviewVariable var =
            collector.requestVar(
                "efile_case_subtype", "", "choice", err.options(), Optional.of(err.given()));
        collector.addWrong(var);
      }
    } else if (isFirstIndexedFiling) {
      InterviewVariable var =
          collector.requestVar("efile_case_subtype", "subtype (not always present)", "text");
      collector.addOptional(var);
      entities.setCaseSubtypeCode(Optional.empty());
    } else {
      entities.setCaseSubtypeCode(Optional.empty());
    }

    // Get the interview metadablock TODO(brycew-later): just one for now
    // log.info("Keyset: {}", metadataElems.fieldNames());

    var caseCat = entities.getCaseCategoryCode();
    var caseType = entities.getCaseTypeCode();
    log.info("Getting case category code of {}", caseCat);
    var res = parser.retrieveFilingOptions(caseCat, caseType, isInitialFiling);
    if (res.isErr()) {
      collector.error(
          FilingError.malformedInterview(
              "Need a filing type! FilingTypes are empty, so "
                  + caseCat
                  + " and "
                  + caseType
                  + " are restricted"));
    }

    var filingOptions = res.unwrapOrElseThrow();
    entities.setFilings(
        extractFilingDocs(
            node.get("al_court_bundle"),
            node.get("comments_to_clerk"),
            varToPartyId,
            filingOptions,
            isInitialFiling,
            entities.getServiceContacts().size() > 0,
            parser,
            collector));
    if (entities.getFilings().isEmpty()) {
      log.error("There are no filings in the envelope?");
      FilingError err =
          FilingError.malformedInterview(
              "the envelope needs at least one filing as a bundle and that has sub documents, each"
                  + " with a PDF URL, or needs to have that info itself");
      collector.error(err);
    }

    entities.setPaymentId(extractNullableString(node.get("tyler_payment_id")));

    var formFiller = users.stream().filter(u -> u.isFormFiller()).findFirst();
    if (formFiller.isPresent()) {
      if (formFiller.get().getContactInfo().getEmail().isPresent()) {
        log.info(
            "Using user {} as lead_contact because `is_form_filler` is true (this is what the EFM will do as well)",
            formFiller.get().getId());
        entities.setLeadContact(formFiller.get());
      } else {
        log.warn(
            "I want to use user {} as lead_contact, but they don't have an email! Should set it, but will use the account email instead",
            formFiller.get().getId());
        entities.setLeadContact(formFiller.get());
      }
    } else {
      JsonNode leadJson = node.get("lead_contact");
      if (leadJson != null && !leadJson.isNull()) {
        collector.pushAttributeStack("lead_contact");
        Result<Person, FilingError> per =
            PersonDocassembleJacksonDeserializer.fromNode(leadJson, parser, collector);
        collector.popAttributeStack();
        if (per.isErr()) {
          FilingError ex = per.unwrapErrOrElseThrow();
          log.warn("Person exception: ", ex);
          collector.error(ex);
        } else {
          Person person = per.unwrapOrElseThrow();
          entities.setLeadContact(person);
          // Email might be empty, but that will be fixed later
        }
      }
    }

    //// Cross Ref
    var varBuilder = collector.varBuilder().name("cross_references");
    var mapRes = JsonHelpers.unwrapSimpleDict(node.get("cross_references"));
    if (mapRes.isErr()) {
      collector.addWrong(varBuilder.build());
    } else {
      var crossMap = mapRes.unwrapOrElseThrow();
      var crossRes = parser.getCrossRefIds(crossMap.orElse(Map.of()), entities.getCaseTypeCode());
      if (crossRes.isErr()) {
        collector.addCrossRefError(crossRes.unwrapErrOrElseThrow(), varBuilder);
      } else {
        entities.setCrossRefs(crossRes.unwrapOrElseThrow());
      }
    }

    /// Procedure Remedy
    var procRemRes =
        parser.vetProcedureRemedy(
            getStringMember(node, "procedure_remedy"), isInitialFiling, caseCat);
    if (procRemRes.isErr()) {
      var procRemBuilder = collector.varBuilder().name("procedure_remedy");
      collector.addCodeError(procRemRes.expectErr(""), procRemBuilder);
    } else {
      entities.setProcedureRemedy(procRemRes.expect(""));
    }

    /// Damage Amount
    var damageAmountRes =
        parser.vetDamageAmount(isInitialFiling, caseCat, getStringMember(node, "damage_amount"));
    if (damageAmountRes.isErr()) {
      var damageAmountBuilder = collector.varBuilder().name("damage_amount");
      collector.addCodeError(damageAmountRes.expectErr(""), damageAmountBuilder);
    } else {
      entities.setDamageAmount(damageAmountRes.expect(""));
    }

    entities.setReturnDate(extractReturnDate(node.get("return_date"), collector));

    var filerTypeRes = parser.vetFilerType(getStringMember(node, "filer_type"));
    if (filerTypeRes.isErr()) {
      var filerTypeBuilder = collector.varBuilder().name("filer_type");
      collector.addCodeError(filerTypeRes.expectErr(""), filerTypeBuilder);
    } else {
      var filerType = filerTypeRes.expect("");
      entities.setFilerType(filerType);
    }

    var maybeAmt = getNumberMember(node, "amount_in_controversy");
    var filingCodes = entities.getFilings().stream().map(d -> d.getFilingCode()).toList();
    var amtRes = parser.vetAmountInControversy(maybeAmt, filingCodes);
    if (amtRes.isErr()) {
      collector.error(
          FilingError.malformedInterview("ad danum amount, Amount in controversy required"));
    } else {
      entities.setAmountInControversy(amtRes.expect(""));
    }

    var maybeMax = getNumberMember(node, "max_fee_amount");
    entities.setMaxFeeAmount(parser.vetMaxAmount(maybeMax));

    var maybeCauseOfAction = getStringMember(node, "cause_of_action_code");
    entities.setCauseOfActionCode(maybeCauseOfAction);

    boolean contestedCase = false;
    JsonNode jsonContested = node.get("is_contested_case");
    if (jsonContested != null && jsonContested.isBoolean()) {
      contestedCase = jsonContested.asBoolean();
    }
    entities.setIsContestedCase(contestedCase);

    boolean outOfState = false;
    if (node.has("out_of_state")) {
      outOfState = node.get("out_of_state").asBoolean(false);
    }
    entities.setOutOfState(outOfState);

    var emailTemplates =
        new EmailTemplates(
            getStringDefault(node, "email_confirmation_contents", ""),
            getStringDefault(node, "email_confirmation_subject", ""),
            getStringDefault(node, "acceptance_contents", ""),
            getStringDefault(node, "acceptance_subject", ""),
            getStringDefault(node, "rejected_contents", ""),
            getStringDefault(node, "rejected_subject", ""),
            getStringDefault(node, "neutral_contents", ""),
            getStringDefault(node, "neutral_subject", ""),
            getStringDefault(node, "from_email", ""));

    entities.setEmailTemplates(emailTemplates);

    return entities;
  }

  private static List<String> extractAttorneyIds(JsonNode attorneyIdsJson) {
    List<String> ids = new ArrayList<>();
    if (attorneyIdsJson != null && attorneyIdsJson.isArray()) {
      attorneyIdsJson.elements().forEachRemaining(jId -> ids.add(jId.asText()));
    }
    return ids;
  }

  private static Map<PartyId, List<String>> extractPartyAttorneyMap(
      JsonNode maybePartyToAttorney, Map<String, PartyId> varToPartyId) {
    Map<PartyId, List<String>> partyToAttorney = new HashMap<>();
    var partyToAttorneyRes = JsonHelpers.unwrapDADict(maybePartyToAttorney);
    if (partyToAttorneyRes.isErr()) {
      log.warn("partyToAttorneyMap in filing info is ill-formed!");
      return partyToAttorney;
    }
    var partyToAttorneyJson = partyToAttorneyRes.unwrapOrElseThrow();
    log.info("varToPartyId: {}", varToPartyId);
    if (partyToAttorneyJson.isPresent()) {
      Set<Entry<String, JsonNode>> fields = partyToAttorneyJson.get().properties();
      for (var elem : fields) {
        final String userStr = elem.getKey();
        PartyId realId = null;
        if (varToPartyId.containsKey(userStr)) {
          realId = varToPartyId.get(userStr);
        } else {
          realId = PartyId.Already(userStr);
        }
        log.info("filing party for attorney map: {}: {}", userStr, realId);
        // Get the attorney elements (just strings in a list or DAList) into this Java List
        var theseAttorneys = new ArrayList<String>();
        JsonHelpers.unwrapDAList(elem.getValue())
            .ifPresent(x -> x.elements().forEachRemaining(v -> theseAttorneys.add(v.asText())));
        partyToAttorney.put(realId, theseAttorneys);
      }
    }
    return partyToAttorney;
  }

  private static List<CaseServiceContact> extractServiceContacts(
      JsonNode maybeContacts, Map<String, PartyId> varToPartyId, InfoCollector collector)
      throws FilingError {
    Optional<JsonNode> serviceContactsJson = JsonHelpers.unwrapDAList(maybeContacts);
    if (serviceContactsJson.isPresent()) {
      List<CaseServiceContact> contacts = new ArrayList<>();
      Iterable<JsonNode> servObjs = serviceContactsJson.get()::elements;
      int servIdx = 0;
      for (JsonNode servObj : servObjs) {
        collector.pushAttributeStack("service_contacts[" + servIdx + "]");
        Optional<PartyId> realId = Optional.empty();
        JsonNode partyAssoc = servObj.get("party_association");
        if (partyAssoc != null && partyAssoc.isTextual()) {
          if (varToPartyId.containsKey(partyAssoc.asText())) {
            realId = Optional.of(varToPartyId.get(partyAssoc.asText()));
          } else {
            realId = Optional.of(PartyId.Already(partyAssoc.asText()));
          }
          log.info(
              "Filing party id ({}) for service party assoc ({}): {}",
              partyAssoc.asText(),
              servObj.get("contact_id").asText(),
              realId);
        } else if (partyAssoc != null && !partyAssoc.isNull()) {
          log.warn("What is party_association? should be text: {}", partyAssoc);
          collector.addWrong(
              collector.requestVar(
                  "party_association",
                  "Party association should be text, is" + partyAssoc.toString(),
                  "text",
                  List.of(),
                  Optional.of(partyAssoc.toString())));
        }
        JsonNode contactId = servObj.get("contact_id");
        if (contactId == null || !contactId.isTextual()) {
          collector.addWrong(
              collector.requestVar(
                  "contact_id",
                  "Service contacts must have a contact id",
                  "text",
                  List.of(),
                  Optional.ofNullable(contactId).map(JsonNode::toString)));
          contactId = NullNode.getInstance();
        }
        JsonNode serviceType = servObj.get("service_type");
        if (serviceType == null || !serviceType.isTextual()) {
          collector.addWrong(
              collector.requestVar(
                  "service_type",
                  "Service contacts must have a service type code",
                  "text",
                  List.of(),
                  Optional.ofNullable(serviceType).map(JsonNode::toString)));
          serviceType = NullNode.getInstance();
        }
        CaseServiceContact contact =
            new CaseServiceContact(contactId.asText(), serviceType.asText(), realId);
        contacts.add(contact);
        servIdx++;
        collector.popAttributeStack();
      }
      return contacts;
    } else {
      return List.of();
    }
  }

  private static List<FilingDoc> extractFilingDocs(
      JsonNode bundle,
      JsonNode clerkComments,
      Map<String, PartyId> varToPartyId,
      List<NameAndCode> filingOptions,
      boolean isInitialFiling,
      boolean hasServiceContacts,
      CodesParser parser,
      InfoCollector collector)
      throws FilingError {
    List<FilingDoc> filingDocs = new ArrayList<FilingDoc>();
    final InterviewVariable bundleVar =
        collector.requestVar("al_court_bundle", "The full court bundle", "ALDocumentBundle");
    if (bundle == null) {
      collector.addRequired(bundleVar);
    }
    Optional<JsonNode> maybeElems = JsonHelpers.unwrapDAList(bundle);
    if (maybeElems.isEmpty()) {
      throw FilingError.malformedInterview(
          "al_court_bundle should be a JSON object with a elements array (i.e. a python DAList)");
    }
    JsonNode elems = maybeElems.get();
    if (elems == null || elems.isEmpty()) {
      elems = NullNode.getInstance();
      collector.addRequired(bundleVar);
    }

    for (int i = 0; i < elems.size(); i++) {
      try {
        collector.pushAttributeStack("al_court_bundle.elements[" + i + "]");
        Optional<FilingDoc> maybeDoc =
            FilingDocDocassembleJacksonDeserializer.fromNode(
                elems.get(i),
                varToPartyId,
                filingDocs.size(),
                filingOptions,
                isInitialFiling,
                hasServiceContacts,
                parser,
                collector);
        collector.popAttributeStack();
        maybeDoc.ifPresent(
            doc -> {
              log.info("Adding this doc to filingDocs: {}", doc);
              filingDocs.add(doc);
            });
      } catch (FilingError err) {
        if (err.getType().equals(FilingError.Type.MissingRequired)) {
          collector.addRequired(err.getMissingVariable().get());
        }
        throw err;
      }
    }
    if (clerkComments != null && clerkComments.isTextual()) {
      String filingComments = clerkComments.asText("");
      if (!filingDocs.isEmpty()) {
        filingDocs.get(0).setFilingComments(filingComments);
      }
    }
    return filingDocs;
  }

  private static Optional<LocalDate> extractReturnDate(
      JsonNode jsonReturnDate, InfoCollector collector) throws FilingError {
    Optional<LocalDate> maybeReturnDate = Optional.empty();
    if (jsonReturnDate != null
        && jsonReturnDate.isTextual()
        && !jsonReturnDate.asText("").isBlank()) {
      // TODO(#47): Time zone user is using?
      try {
        maybeReturnDate =
            Optional.of(LocalDate.parse(jsonReturnDate.asText(), DateTimeFormatter.ISO_DATE));
      } catch (DateTimeParseException ex) {
        InterviewVariable var =
            collector.requestVar(
                "return_date",
                "Should be as YYYY-MM-DD+01:00",
                "date",
                List.of(),
                Optional.of(jsonReturnDate.asText()));
        collector.addWrong(var);
      }
    }
    return maybeReturnDate;
  }

  private Optional<LowerCourtInfo> extractLowerCourt(JsonNode node, InfoCollector collector)
      throws FilingError {
    if (node == null) {
      return Optional.empty();
    }
    JsonNode jsonLowerCase = node.get("lower_court_case");
    if (jsonLowerCase == null || jsonLowerCase.isNull()) {
      return Optional.empty();
    }
    String judgeName = "";
    collector.pushAttributeStack("lower_court_case");
    if (jsonLowerCase.get("judge").isTextual()) {
      judgeName = jsonLowerCase.get("judge").asText();
    } else if (jsonLowerCase.get("judge").isObject()) {
      collector.pushAttributeStack("judge");
      judgeName =
          NameDocassembleDeserializer.fromNode(
                  jsonLowerCase.get("judge"), false, parser, collector, true)
              .makeFullName();
      collector.popAttributeStack();
    }
    Optional<String> title = JsonHelpers.getStringMember(jsonLowerCase, "title");
    Optional<String> docketNumber = JsonHelpers.getStringMember(jsonLowerCase, "docket_number");
    collector.popAttributeStack();
    // TODO(brycew): this one's tricky; `trial_court` is the current court if it's a non-appellate
    // case, but is the lower court if it is an appellate case, but at this point, we don't know
    // for sure that this is an appellate case, but likely is, since lower_court_case exists.
    // So we'll use `trial_court.tyler_lower_court_code`.
    String lowerCourtCode = "";
    if (node.has("trial_court") && node.get("trial_court").isObject()) {
      Optional<String> maybeCodeText = Optional.empty();
      // TODO(brycew): HACK HACK HACK! Should be a better way to handle lower court codes than
      // this, but it's broken on prod
      if (tylerEnv == TylerEnv.PROD) {
        maybeCodeText =
            JsonHelpers.getStringMember(node.get("trial_court"), "tyler_prod_lower_court_code");
      } else {
        maybeCodeText =
            JsonHelpers.getStringMember(node.get("trial_court"), "tyler_lower_court_code");
      }
      if (maybeCodeText.isPresent()) {
        lowerCourtCode = maybeCodeText.get();
      }
    }
    return Optional.of(
        new LowerCourtInfo(title.orElse(""), docketNumber.orElse(""), lowerCourtCode, judgeName));
  }

  private static String extractNullableString(JsonNode json) {
    if (json != null && json.isTextual()) {
      return json.asText();
    }
    return null;
  }

  public static <T> Optional<T> unwrapAtty(
      Result<Optional<T>, AttorneyError> res, String name, InfoCollector collector)
      throws FilingError {
    if (res.isErr()) {
      var attyErr = res.expectErr("");
      var builder = collector.varBuilder().name(name);
      switch (attyErr) {
        case RequiredAttorneys reqAtty ->
            collector.addWrong(builder.appendDesc("Attorneys are required").build());
        case NoMultipleAttorneys noMult ->
            collector.addWrong(
                builder.appendDesc("Multiple attorneys per party are not allowed").build());
      }
      return Optional.empty();
    } else {
      return res.expect("");
    }
  }

  @Override
  public FilingInformation deserialize(JsonParser p, DeserializationContext ctxt)
      throws IOException, JsonProcessingException {
    JsonNode node = p.readValueAsTree();
    try {
      return fromNode(node, this.classCollector);
    } catch (FilingError err) {
      throw new JsonExtractException(p, err);
    }
  }
}
