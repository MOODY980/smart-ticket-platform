import bcrypt
# Generate a hash for password "123456"
new_hash = bcrypt.hashpw(b"123456", bcrypt.gensalt(rounds=10))
print(f"new hash for 123456: {new_hash.decode()}")
# Verify
print(f"matches: {bcrypt.checkpw(b'123456', new_hash)}")