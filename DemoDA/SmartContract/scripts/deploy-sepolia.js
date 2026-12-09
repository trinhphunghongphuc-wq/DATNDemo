import { network } from "hardhat";

const { ethers } = await network.connect("sepolia");

const chain = await ethers.provider.getNetwork();

if (chain.chainId !== 11155111n) {
  throw new Error("Wrong network: expected Sepolia");
}

const [deployer] = await ethers.getSigners();
const balance = await ethers.provider.getBalance(deployer.address);

console.log("Deployer:", deployer.address);
console.log("Balance:", ethers.formatEther(balance), "ETH");

const contracts = [
  ["TraceabilityRegistry", "BLOCKCHAIN_CONTRACT_ADDRESS"],
  ["CertificationBenchmark", "BLOCKCHAIN_BENCHMARK_CONTRACT_ADDRESS"],
  ["WalletTraceabilityRegistry", "BLOCKCHAIN_WALLET_CONTRACT_ADDRESS"]
];

for (const [name, envName] of contracts) {
  console.log("Deploying:", name);

  const contract = await ethers.deployContract(name);
  await contract.waitForDeployment();

  console.log(envName + "=" + await contract.getAddress());
}

console.log("Deployment completed!");