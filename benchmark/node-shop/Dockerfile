FROM node:20-alpine

WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev
COPY src ./src

ENV NODE_ENV=production
EXPOSE 3000
CMD ["node", "--inspect=0.0.0.0:9229", "src/server.js"]
