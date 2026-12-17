package com.medibridge;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.google.i18n.phonenumbers.PhoneNumberUtil;

final class MediBridgeCountries {
    private static final PhoneNumberUtil PHONE_NUMBER_UTIL = PhoneNumberUtil.getInstance();
    private static final Map<String, String> COUNTRY_NAMES = Arrays.stream(Locale.getISOCountries())
            .collect(java.util.stream.Collectors.toUnmodifiableMap(
                    code -> code,
                    code -> new Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH)));

    private MediBridgeCountries() {}

    static String name(String code) {
        return COUNTRY_NAMES.get(code);
    }

    static List<Map<String, String>> all() {
        return COUNTRY_NAMES.entrySet().stream()
                .sorted(Comparator.comparing(Map.Entry<String, String>::getValue))
                .map(country -> Map.of(
                        "code", country.getKey(),
                        "name", country.getValue(),
                        "callingCode", callingCode(country.getKey())))
                .toList();
    }

    private static String callingCode(String region) {
        int code = PHONE_NUMBER_UTIL.getCountryCodeForRegion(region);
        return code == 0 ? "" : "+" + code;
    }
}
