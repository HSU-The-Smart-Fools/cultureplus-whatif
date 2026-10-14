package com.whatif.common.hash;

/**
 * [인터페이스 3/5] Idempotency용 정규 JSON 해시 (CONTRACT.md 3장).
 * 입력은 JSON 트리: Map&lt;String,?&gt;, List&lt;?&gt;, String, Number, Boolean, null.
 * 규칙: 객체 키를 재귀적으로 오름차순 정렬, 구분자 앞뒤 공백 없음, 배열은 입력 순서 유지(정규화는 호출 전에 끝낸다), UTF-8.
 * 호출: B2가 P06 접수 시 정규화된 Public body(Plan 메타 포함)를 넘긴다.
 */
public interface CanonicalHasher {
    String canonicalJson(Object jsonTree);
    /** SHA-256 소문자 16진수 64자 */
    String sha256Hex(Object jsonTree);
}
