FROM eclipse-temurin:21-jre
WORKDIR /app
RUN groupadd --system --gid 10001 flowforge \
    && useradd --system --uid 10001 --gid 10001 flowforge \
    && install -d -o flowforge -g flowforge /var/lib/flowforge/avatars
COPY target/flowforge-*.jar /app/flowforge.jar
ENV SPRING_PROFILES_ACTIVE=prod AVATAR_DIRECTORY=/var/lib/flowforge/avatars
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/flowforge.jar"]
