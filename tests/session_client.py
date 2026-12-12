"""HTTP client for the isolated integration checks."""
import json
import urllib.error
import urllib.request
from http.cookiejar import CookieJar


class Client:
    def __init__(self, base):
        self.base = base + "/api"
        self.cookies = CookieJar()
        self.http = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cookies))

    def request(self, path, data=None, expected=200, csrf=True, account=None):
        headers = {"Content-Type": "application/json"}
        if account is not None:
            headers["X-Workspace-Account"] = account
        if data is not None and csrf:
            headers["X-CSRF-TOKEN"] = self.request("/csrf")["token"]
        body = json.dumps(data).encode() if data is not None else None
        req = urllib.request.Request(self.base + path, data=body, headers=headers)
        try:
            response = self.http.open(req, timeout=10)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            assert response.status == expected, (path, response.status, expected)
            return json.load(response)

    def login(self, code, password, expected=200):
        return self.request("/login", {"username": code, "password": password}, expected)
