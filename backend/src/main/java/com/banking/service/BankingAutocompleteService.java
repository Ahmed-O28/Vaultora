package com.banking.service;

import com.banking.dto.AutocompleteSuggestion;
import com.banking.model.Beneficiary;
import com.banking.model.Biller;
import com.banking.repository.BeneficiaryRepository;
import com.banking.repository.BillerRepository;
import com.banking.systemdesign.autocomplete.BankingTrie;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

@Service
public class BankingAutocompleteService {
    private final BeneficiaryRepository beneficiaries;
    private final BillerRepository billers;
    private final AutocompleteCache cache;

    public BankingAutocompleteService(BeneficiaryRepository beneficiaries, BillerRepository billers,
                                      AutocompleteCache cache) {
        this.beneficiaries = beneficiaries;
        this.billers = billers;
        this.cache = cache;
    }

    public List<AutocompleteSuggestion> suggestBeneficiaries(Long customerId, String prefix, int limit) {
        String query = normalize(prefix);
        if (customerId == null || query.isEmpty()) return List.of();
        int max = boundedLimit(limit);
        return cache.search("bene:" + customerId, query, max, () -> {
            BankingTrie trie = new BankingTrie();
            for (Beneficiary payee : beneficiaries.findByCustomerId(customerId)) {
                String account = payee.getBeneficiaryAccountNumber();
                String name = payee.getNickname();
                String masked = maskAccount(account);
                if (name == null || name.isBlank()) name = "Saved payee";
                var suggestion = new AutocompleteSuggestion(name, "BENEFICIARY", masked,
                        name + " (" + masked + ")");
                // Nicknames and masked numbers may collide. Resolve by this customer's saved ID.
                suggestion.setBeneficiaryId(payee.getBeneficiaryId());
                trie.indexName(name, suggestion);
                trie.insert(account, suggestion);
            }
            return trie.searchPrefix(query, max);
        });
    }

    public List<AutocompleteSuggestion> suggestBillers(String prefix, int limit) {
        String query = normalize(prefix);
        if (query.isEmpty()) return List.of();
        int max = boundedLimit(limit);
        return cache.search("billers", query, max, () -> {
            BankingTrie trie = new BankingTrie();
            for (Biller biller : billers.findByStatusIgnoreCase("ACTIVE")) {
                String name = biller.getName();
                String id = biller.getBillerId();
                var suggestion = new AutocompleteSuggestion(name, "BILLER", id, name + " · " + id);
                trie.indexName(name, suggestion);
                trie.insert(id, suggestion);
            }
            return trie.searchPrefix(query, max);
        });
    }

    public void invalidateCustomerBeneficiaryCache(Long customerId) {
        cache.invalidateAfterCommit("bene:" + customerId);
    }

    private static String normalize(String prefix) {
        if (prefix == null || prefix.length() > 100) return "";
        String normalized = prefix.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return normalized.length() > 50 ? "" : normalized;
    }

    public static int boundedLimit(int limit) {
        return limit <= 0 ? 5 : Math.min(limit, 20);
    }

    private String maskAccount(String account) {
        if (account == null || account.length() <= 4) return "****";
        String prefix = account.startsWith("ACC-") ? "ACC-" : "";
        return prefix + "***" + account.substring(account.length() - 2);
    }
}
