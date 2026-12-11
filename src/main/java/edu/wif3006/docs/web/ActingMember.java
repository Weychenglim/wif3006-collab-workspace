package edu.wif3006.docs.web;

import jakarta.servlet.http.HttpServletRequest;

// who is acting on this request; Module 1 login can replace the demo version
public interface ActingMember {
    String memberId(HttpServletRequest request);
}
