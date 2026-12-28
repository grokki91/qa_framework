FROM node:24-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginx:alpine
# Образ nginx сам подставляет переменные окружения в шаблон. Фильтр не даёт ему тронуть переменные nginx
ENV NGINX_ENVSUBST_FILTER="_PORT$"
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /src/dist /usr/share/nginx/html
