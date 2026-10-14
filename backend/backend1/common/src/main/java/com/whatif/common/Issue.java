package com.whatif.common;

/** 계약의 Issue {code, message, field}. field는 null 가능. */
public record Issue(String code, String message, String field) {
    public static Issue of(String code, String message, String field) { return new Issue(code, message, field); }
}
