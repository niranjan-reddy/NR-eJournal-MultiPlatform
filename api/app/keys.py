from cryptography.fernet import Fernet

if __name__ == "__main__":
    print("TOKEN_ENCRYPTION_KEY=" + Fernet.generate_key().decode())
    print("JOURNAL_DATA_KEY=" + Fernet.generate_key().decode())
