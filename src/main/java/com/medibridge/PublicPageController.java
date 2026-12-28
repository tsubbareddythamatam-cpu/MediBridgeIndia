package com.medibridge;

import java.util.Map;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PublicPageController {
    private static final Map<String, String> PAGES = Map.of(
            "/about", "/about.html",
            "/treatments", "/treatments.html",
            "/hospitals", "/hospitals.html",
            "/doctors", "/doctors.html",
            "/country-guides", "/country-guides.html",
            "/patient-services", "/patient-services.html",
            "/home-healthcare", "/home-healthcare.html",
            "/contact", "/contact.html");

    @GetMapping({
            "/about", "/treatments", "/hospitals", "/doctors",
            "/country-guides", "/patient-services", "/home-healthcare", "/contact"
    })
    public String page(jakarta.servlet.http.HttpServletRequest request) {
        return "forward:" + PAGES.get(request.getRequestURI());
    }

    @GetMapping({"/hospital/{id}", "/doctor/{id}"})
    public String providerProfile(jakarta.servlet.http.HttpServletRequest request) {
        return "forward:" + (request.getRequestURI().startsWith("/doctor/")
                ? "/doctor-detail.html" : "/hospital-detail.html");
    }

    @GetMapping("/country-guide/{slug}")
    public String countryGuide() {
        return "forward:/content-page.html";
    }
}
