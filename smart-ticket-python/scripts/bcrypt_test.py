import bcrypt
hash_to_test = "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
print(f"hash length: {len(hash_to_test)}")
print(f"matches 123456: {bcrypt.checkpw(b'123456', hash_to_test.encode())}")