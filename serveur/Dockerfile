# Passerelle SMS -> horloge : Node.js et une page HTML, aucune dépendance à installer.
FROM node:22-alpine
WORKDIR /app
COPY server.js tableau.html /app/
# /data (le message en cours de chaque horloge) est un volume, écrit par un utilisateur non privilégié.
RUN mkdir -p /data && chown node:node /data
USER node
VOLUME ["/data"]
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=5s --start-period=5s \
  CMD node -e "fetch('http://127.0.0.1:8080/health').then(r=>process.exit(r.ok?0:1),()=>process.exit(1))"
CMD ["node", "server.js"]
