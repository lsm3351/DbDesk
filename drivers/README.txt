JDBC 드라이버 jar 를 이 폴더에 넣으세요 (git 에는 올리지 않음).
  MariaDB    : mariadb-java-client-3.x.jar
  PostgreSQL : postgresql-42.x.jar
  Oracle     : ojdbc8-21.x.jar  (Oracle 라이선스 때문에 직접 받기)
빌드하면 target\db-desk\drivers 로 복사되고, 프로그램이 시작할 때 읽습니다.