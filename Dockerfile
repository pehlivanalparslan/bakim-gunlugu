# Web ve sunucu tek imajda: tarayıcı ile API aynı adresten gelir, ayrı bir web sunucusu ve CORS gerekmez.
FROM --platform=$BUILDPLATFORM node:24-alpine AS web
WORKDIR /src/web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web ./
COPY contract/i18n ../contract/i18n
COPY contract/recipes ../contract/recipes
COPY contract/voice-en.json ../contract/voice-en.json
COPY contract/emergency-numbers.json ../contract/emergency-numbers.json
RUN npm run build

FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-21 AS server
WORKDIR /src/backend-spring
COPY backend-spring/pom.xml ./
RUN mvn -B -ntp -q dependency:go-offline
COPY contract ../contract
COPY backend-spring/src src
COPY --from=web /src/web/dist src/main/resources/static
RUN mvn -B -ntp -q -DskipTests package \
 && java -Djarmode=tools -jar target/backend-spring-0.1.0.jar extract --layers --destination /app

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 --no-create-home gunluk
WORKDIR /app
# Az değişen katman önce: yeni sürüm yalnız uygulamanın kendi katmanını yükler.
COPY --from=server /app/dependencies/ ./
COPY --from=server /app/spring-boot-loader/ ./
COPY --from=server /app/snapshot-dependencies/ ./
COPY --from=server /app/application/ ./
# Sınıflar bir kez yüklenip arşivlenir; kapalı duran sunucu daha çabuk açılır. Boş bir ev günlüğüyle yapılır, geride kayıt veya anahtar kalmaz.
RUN java -XX:ArchiveClassesAtExit=siniflar.jsa -Dspring.context.exit=onRefresh -jar backend-spring-0.1.0.jar --spring.profiles.active=kisisel \
      --diary.database=/tmp/hazirlik/gunluk.db --user.home=/tmp/hazirlik --separate-doses.file= --news.service=none > /dev/null \
 && rm -rf /tmp/* && chmod 644 siniflar.jsa
USER 10001
ENV SPRING_PROFILES_ACTIVE=bulut JAVA_TOOL_OPTIONS="-XX:SharedArchiveFile=/app/siniflar.jsa -Xshare:auto -XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "backend-spring-0.1.0.jar"]
