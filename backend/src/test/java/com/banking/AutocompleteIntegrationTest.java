package com.banking;

import com.banking.dto.AutocompleteSuggestion;
import com.banking.model.Beneficiary;
import com.banking.repository.BeneficiaryRepository;
import com.banking.repository.CustomerRepository;
import com.banking.service.BankingAutocompleteService;
import com.banking.service.BillerService;
import com.banking.service.JwtService;
import com.banking.systemdesign.autocomplete.BankingTrie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AutocompleteIntegrationTest {
    @Autowired BankingAutocompleteService service;
    @Autowired BillerService billers;
    @Autowired BeneficiaryRepository payees;
    @Autowired CustomerRepository customers;
    @Autowired JwtService jwt;
    @Autowired MockMvc mvc;

    @Test
    void activeCatalogIncludesTaxAndMatchesBillerIds() {
        assertThat(service.suggestBillers("  Tax  ", 5)).extracting(AutocompleteSuggestion::getReferenceId)
                .containsExactly("TAX-001");
        assertThat(service.suggestBillers("elec-00", 5)).extracting(AutocompleteSuggestion::getTerm)
                .containsExactly("City Electric Co.");
        assertThat(service.suggestBillers("Fiber", 5)).isEmpty();
        assertThat(service.suggestBillers("   ", 5)).isEmpty();
    }

    @Test
    void changingStatusInvalidatesPositiveAndNegativeMatches() {
        assertThat(service.suggestBillers("metro", 5)).hasSize(1);
        try {
            billers.updateBillerStatus("WATER-001", "INACTIVE");
            assertThat(service.suggestBillers("metro", 5)).isEmpty();
        } finally {
            billers.updateBillerStatus("WATER-001", "ACTIVE");
        }
        assertThat(service.suggestBillers("metro", 5)).hasSize(1);
    }

    @Test
    @Transactional
    void sameNicknameHasDistinctIdsAndMissingNicknameIsSafe() {
        var one = payees.save(new Beneficiary(98765L, "ACC-1234", "Sam"));
        var two = payees.save(new Beneficiary(98765L, "ACC-5674", "Sam"));
        payees.save(new Beneficiary(98765L, "ACC-5678", null));
        var results = service.suggestBeneficiaries(98765L, "sa", 5);
        assertThat(results).hasSize(3);
        assertThat(results).extracting(AutocompleteSuggestion::getBeneficiaryId)
                .contains(one.getBeneficiaryId(), two.getBeneficiaryId());
        assertThat(results).allMatch(s -> s.getReferenceId().contains("***"));
        assertThat(service.suggestBeneficiaries(98766L, "sa", 5)).isEmpty();
    }

    @Test
    void exactAndLeadingNamesBeatTokenMatchesWithoutDuplicateSuggestions() {
        var trie = new BankingTrie();
        var token = new AutocompleteSuggestion("First Union", "BILLER", "A", "A");
        var leading = new AutocompleteSuggestion("Union Bank", "BILLER", "B", "B");
        var exact = new AutocompleteSuggestion("Union", "BILLER", "C", "C");
        for (var item : java.util.List.of(token, leading, exact)) trie.indexName(item.getTerm(), item);
        assertThat(trie.searchPrefix("UNION", 5)).containsExactly(exact, leading, token);
        assertThat(trie.searchPrefix("union", 1)).containsExactly(exact);
    }

    @Test
    void combinedResultsHonorOneSlotEvenWhenBothSourcesMatch() throws Exception {
        var alice = customers.findByEmail("alice@bank.local").orElseThrow();
        var id = alice.getCustomerId();
        var token = jwt.generateToken(id, alice.getEmail());
        // Bob (Roommate) and Rates & Taxes Office both have a word starting with r.
        mvc.perform(get("/api/customers/{id}/autocomplete", id)
                        .param("query", "r").param("limit", "1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].category").value("BENEFICIARY"));
    }
}
