-- 팀원 한 명의 DB 계정을 만든다. 마스터 계정으로 사람마다 한 번 실행한다 (README "팀원 RDS 접속")
-- 실행 전에 <이름>을 모두 영문 이름으로 바꾼다 (이 파일에는 커밋하지 않는다)
-- 비밀번호는 MySQL이 난수로 만들어 결과로 한 번만 보여 준다 → 본인에게만 개인 메시지로 전달한다

CREATE USER 'sniptext_<이름>'@'%' IDENTIFIED BY RANDOM PASSWORD REQUIRE SSL;

-- 데이터 조회·수정만. 테이블 구조는 플라이웨이로만 바꾸므로 CREATE·ALTER·DROP은 주지 않는다
GRANT SELECT, INSERT, UPDATE, DELETE
  ON sniptext_dev.* TO 'sniptext_<이름>'@'%';

SHOW GRANTS FOR 'sniptext_<이름>'@'%';

-- 회수: DROP USER 'sniptext_<이름>'@'%';
