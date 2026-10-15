import firebase_admin
from firebase_admin import credentials, messaging
from datetime import timedelta


class FcmSender:
    def __init__(self):
        self.app = firebase_admin.initialize_app(credentials.ApplicationDefault(), {"httpTimeout": 15}, name="site-push")

    def send(self, fid, data):
        messaging.send(messaging.Message(fid=fid, data=data, android=messaging.AndroidConfig(priority="high", ttl=timedelta(hours=24))), app=self.app)

    def close(self):
        firebase_admin.delete_app(self.app)


class PushDelivery:
    def __init__(self, store, sender, clock):
        self.store, self.sender, self.clock = store, sender, clock

    def step(self):
        item = self.store.claim(self.clock())
        if item is None:
            return False
        try:
            self.sender.send(item["fid"], item["data"])
        except messaging.UnregisteredError:
            self.store.fail(item, self.clock(), invalid_fid=True)
        except Exception:
            # Never log FIDs, device credentials, private keys or provider response bodies.
            self.store.fail(item, self.clock())
        else:
            self.store.acknowledge(item)
        return True
