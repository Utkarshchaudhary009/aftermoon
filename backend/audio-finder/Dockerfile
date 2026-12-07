FROM node:20-alpine
WORKDIR /app
COPY --chown=node:node package.json handler.js index.js ./
RUN mkdir -p /app/downloads && chown -R node:node /app/downloads
ENV NODE_ENV=production
ENV DOWNLOADS_DIR=/app/downloads
EXPOSE 8081
USER node
CMD ["node", "index.js"]
