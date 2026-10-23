/**
 * plan·simulation·simulation_result 테이블의 행 저장·조회 (Spring JDBC, JPA 없음).
 *
 * <ul>
 *   <li>*Row: 테이블 한 행을 그대로 옮긴 값. 컬럼과 1:1이며 도메인 규칙 검증은 하지 않는다(일관성은 DB CHECK가 최종 보장).</li>
 *   <li>JSONB 컬럼(*Json)은 JSON 텍스트 String이다. 직렬화·역직렬화는 호출자(서비스 계층)가 한다.
 *       PostgreSQL jsonb는 의미만 보존하고 텍스트는 정규화한다(키 순서·공백·중복 키). 원문 바이트가 필요하면 별도 컬럼이 필요하다.</li>
 *   <li>timestamptz는 {@link java.time.Instant}, date는 {@link java.time.LocalDate}. PostgreSQL 정밀도에 맞춰 Instant는 마이크로초로 절삭해 저장한다.</li>
 *   <li>Repository는 트랜잭션을 열지 않는다. 호출자의 트랜잭션(@Transactional, TransactionTemplate)에 참여하고, 없으면 문장 단위 auto-commit이다.</li>
 *   <li>유일성·CHECK·FK 위반은 Spring {@link org.springframework.dao.DataIntegrityViolationException}
 *       (유일성은 {@link org.springframework.dao.DuplicateKeyException})으로 그대로 던진다. 성공으로 바꾸지 않는다.</li>
 * </ul>
 */
package com.whatif.simulation.persistence;
